package dev.colab.mobile;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.concurrent.*;
import org.json.JSONArray;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Independent Android smoke test. No Google account or VM is used. */
public class DeviceTest extends ContextWrapper implements Colab.Interaction {
    static void checkNotebook(Colab cli) throws Exception {
        Path file=Files.createTempFile(cli.workspace().toPath(),"test-",".ipynb");
        try {
            JSONObject metadata=new JSONObject().put("custom",42);
            JSONObject row=new JSONObject().put("metadata",metadata).put("id","hello")
                .put("cell_type","markdown").put("source",new JSONArray().put("# Title\n").put("body"));
            JSONObject doc=new JSONObject().put("metadata",metadata).put("cells",new JSONArray().put(row))
                .put("nbformat",4).put("nbformat_minor",5);
            Files.write(file,doc.toString().getBytes(UTF_8));
            Notebook book=Notebook.open(file.toFile());
            book.insert(0,Notebook.Type.CODE,"print(1)");
            book.insert(1,Notebook.Type.RAW,"raw");
            book.remove(1);
            if(!"# Title\nbody".equals(book.cell(1).source)||book.size()!=2)throw new AssertionError("edit");
            Notebook.Run events=book.new Run(null);
            events.event(new JSONObject().put("index",0).put("event","start"));
            JSONObject display=new JSONObject().put("output_type","display_data").put("metadata",new JSONObject())
                .put("data",new JSONObject().put("text/plain","before"));
            events.event(new JSONObject().put("index",0).put("event","output")
                .put("display","x").put("output",display));
            events.event(new JSONObject().put("index",0).put("event","update").put("display","x")
                .put("output",new JSONObject().put("data",new JSONObject().put("image/png","YQ==")).put("metadata",metadata)));
            events.event(new JSONObject().put("index",0).put("event","end").put("count",8));
            book.save();
            Notebook again=Notebook.open(file.toFile());
            JSONObject saved=new JSONObject(new String(Files.readAllBytes(file),UTF_8));
            if(!again.cell(0).outputs.toString().contains("YQ==") || again.cell(0).executionCount!=8 ||
                saved.getJSONObject("metadata").getInt("custom")!=42 ||
                saved.getJSONArray("cells").getJSONObject(1).getJSONObject("metadata").getInt("custom")!=42 ||
                book.isDirty() || book.interrupt()) throw new AssertionError("save");
            again.setSource(0,"print(2)");
            if(again.cell(0).outputs.length()!=0 || again.cell(0).executionCount!=null)
                throw new AssertionError("stale output");
            try {
                again.saveAs(file.toFile());
                throw new AssertionError("overwrite");
            } catch(FileAlreadyExistsException expected) {}
            System.out.println("Notebook edit, metadata, output updates, save/reopen and collision passed");
        } finally { Files.deleteIfExists(file); }
    }
    static void checkManagement(Colab cli) throws Exception {
        final String id="0000000000000001", job="00000000000000000000000000000002";
        RuntimeHistory history=cli.history();
        history.forget(id);
        Environment config=Environment.builder().workingDirectory("work")
                .gitHub("org/demo","work").pythonPackages("torch").initialize("work/bootstrap.py").build();
        cli.templates().save("example",config);
        if (!cli.templates().load("example").data().toString().equals(config.data().toString()))
            throw new AssertionError("template round trip");
        cli.templates().delete("example");
        try {
            Environment.builder().gitHub("https://secret@github.com/org/repo","repo");
            throw new AssertionError("credential in template");
        } catch(IllegalArgumentException expected) {}
        history.annotate(id,"Sample","work","note","example");
        history.job(id,job,Job.State.PENDING);
        final java.util.List<String> stopped=new java.util.ArrayList<>();
        RuntimeManager.Backend backend=new RuntimeManager.Backend(){
            public java.util.List<Job.Info> jobs(ColabMonitor.Session s) throws Exception {
                return java.util.Collections.singletonList(new Job.Info(
                        new JSONObject().put("id",job).put("status","SUCCEEDED").put("code",0)));
            }
            public void stop(ColabMonitor.Session s) { stopped.add(s.id); }
        };
        RuntimeManager policy=new RuntimeManager(history,5,1,backend);
        JSONObject metrics=new JSONObject().put("cores",4).put("cpu","test").put("kernel","IDLE")
            .put("ram",9999).put("available",111).put("disk",12345).put("free",1234)
            .put("rx",22).put("tx",33).put("uptime",99)
            .put("gpus",new JSONArray().put(new JSONObject().put("name","A100").put("used",1L<<34)));
        JSONObject row=new JSONObject().put("id",id).put("name","test").put("drive","MOUNTED")
            .put("variant","GPU").put("shape","STANDARD").put("accelerator","A100")
            .put("metrics",metrics).put("busy",false);
        JSONObject payload=new JSONObject().put("usage",new JSONObject().put("balance",4).put("hourly",2).put("count",1))
            .put("sessions",new JSONArray().put(row));
        ColabMonitor.Snapshot snapshot=new ColabMonitor.Snapshot(payload);
        if(snapshot.usage.estimatedHours()!=2 || snapshot.sessions.get(0).metrics.gpus.get(0).usedBytes!=(1L<<34))
            throw new AssertionError("metrics");
        policy.releaseAfter(id,job);
        checkEvents(policy.observe(snapshot),"LOW_BALANCE JOB_SUCCEEDED RELEASE_SKIPPED");
        if(!stopped.isEmpty())throw new AssertionError("released mounted VM");
        Thread.sleep(1100);
        checkEvents(policy.observe(new ColabMonitor.Snapshot(payload)),"IDLE");
        checkEvents(policy.observe(new ColabMonitor.Snapshot(payload)),"");
        row.put("drive","UNKNOWN");
        checkEvents(policy.observe(new ColabMonitor.Snapshot(payload)),"");
        row.put("drive","UNMOUNTED");
        policy.releaseAfter(id,job);
        checkEvents(policy.observe(new ColabMonitor.Snapshot(payload)),"DRIVE_LOST RELEASED");
        checkEvents(policy.observe(new ColabMonitor.Snapshot(payload)),"");
        if(!stopped.equals(java.util.Collections.singletonList(id)))throw new AssertionError("wrong VM");
        payload.put("sessions",new JSONArray());
        checkEvents(policy.observe(new ColabMonitor.Snapshot(payload)),"");
        checkEvents(policy.observe(new ColabMonitor.Snapshot(ColabMonitor.Failure.NETWORK)),"");
        checkEvents(policy.observe(new ColabMonitor.Snapshot(payload)),"");
        checkEvents(policy.observe(new ColabMonitor.Snapshot(payload)),"SESSION_ENDED");
        RuntimeHistory.Record record=cli.history().get(id);
        if(record.endedMillis==0 || record.jobs.get(job)!=Job.State.SUCCEEDED ||
                !"note".equals(record.notes) || !"work".equals(record.tags)) throw new AssertionError("history");
        history.forget(id);
        try {
            cli.sessions().list();
            throw new AssertionError("unauthenticated sessions");
        } catch (Session.Failure e) {
            if(!"AUTH_REQUIRED".equals(e.code)) throw e;
        }
        System.out.println("Session SDK, metrics, templates, history, alerts and scoped release passed");
    }
    static void checkEvents(java.util.List<RuntimeManager.Event> events,String expected) {
        String actual="";
        for(RuntimeManager.Event event:events) actual+=" "+event.kind;
        if(!expected.equals(actual.trim()))throw new AssertionError("events: "+actual+" expected "+expected);
    }
    private final File base = new File("/data/local/tmp/colabtest/test");
    private final AssetManager assets;
    private boolean oauth;

    public DeviceTest() throws Exception {
        super(null);
        base.mkdirs();
        assets=AssetManager.class.getConstructor().newInstance();
        AssetManager.class.getMethod("addAssetPath",String.class)
            .invoke(assets, "/data/local/tmp/colabtest/demo.apk");
    }
    public AssetManager getAssets(){return assets;}
    public Context getApplicationContext(){return this;}
    public File getNoBackupFilesDir(){return base;}
    public File getCodeCacheDir(){return base;}
    public File getCacheDir(){return base;}
    public ApplicationInfo getApplicationInfo(){
        ApplicationInfo info=new ApplicationInfo();
        info.nativeLibraryDir="/data/local/tmp/colabtest";
        return info;
    }
    public String authorize(String url){
        oauth=url.startsWith("https://accounts.google.com/") && url.contains("code_challenge=");
        return null;
    }
    public boolean browse(String url){return false;}
    public void edit(File file){}
    private void test() throws Exception {
        Colab cli=new Colab(this);
        Process p=cli.start(this,false,"version");
        drain(p);
        if(p.waitFor()!=0)throw new AssertionError("version");
        p=cli.start(this,false,"drive","--help");
        drain(p);
        if(p.waitFor()!=0)throw new AssertionError("drive help");
        try {
            cli.drive(this).isMounted("missing-session");
            throw new AssertionError("a missing runtime is not an unmounted Drive");
        } catch(IOException expected) {
            if(!expected.getMessage().contains("not found"))throw expected;
        }
        try {
            cli.drive(this).at("/content/../tmp").createAndMount("invalid");
            throw new AssertionError("invalid mount path");
        } catch(IOException expected) {
            if(!expected.getMessage().contains("/content"))throw expected;
        }
        System.out.println("Drive SDK error handling passed");
        Method token=Colab.class.getDeclaredMethod("token",String.class,String.class);
        token.setAccessible(true);
        token.invoke(cli,"save","synthetic-sample");
        if(!token.invoke(cli,"get","").equals("synthetic-sample"))throw new AssertionError("decrypt");
        System.out.println("Keystore round trip passed");
        p=cli.start(this,false,"logout");
        drain(p);
        if(p.waitFor()!=0 || !token.invoke(cli,"get","").equals(""))throw new AssertionError("logout");
        testMonitor(cli);
        checkManagement(cli);
        checkNotebook(cli);
        p=cli.start(this,false,"whoami");
        drain(p);
        if(p.waitFor()==0 || !oauth)throw new AssertionError("OAuth");
        System.out.println("PASS: received PKCE callback and cancelled before exchange");
    }
    private void testMonitor(Colab cli)throws Exception {
        checkSnapshotFields();
        try {
            cli.monitor(4, value -> {}).close();
            throw new AssertionError("accepted sub-minimum interval");
        } catch (IllegalArgumentException expected) {}
        ColabMonitor.Snapshot snapshot = cli.snapshot();
        if(snapshot.sessionsError!=ColabMonitor.Failure.AUTH_REQUIRED ||
           snapshot.usageError!=ColabMonitor.Failure.AUTH_REQUIRED || snapshot.usage!=null)
            throw new AssertionError("silent snapshot without login");
        BlockingQueue<ColabMonitor.Snapshot> updates = new LinkedBlockingQueue<>();
        try(ColabMonitor monitor = cli.monitor(5, updates::add)){
            for(int i=0;i<2;i++){
                ColabMonitor.Snapshot value = updates.poll(35, TimeUnit.SECONDS);
                if(value==null || value.sessionsError!=ColabMonitor.Failure.AUTH_REQUIRED ||
                   monitor.latest()!=value)throw new AssertionError("periodic monitor");
            }
            monitor.refresh();
            if(updates.poll(35,TimeUnit.SECONDS)==null)throw new AssertionError("manual refresh");
        }
        if(updates.poll(6, TimeUnit.SECONDS)!=null)throw new AssertionError("callback after close");
        System.out.println("Monitor silent auth, scheduled refresh, manual refresh and close passed");
    }

    static void checkSnapshotFields() throws Exception {
        JSONObject usage = new JSONObject().put("balance", 12.5).put("hourly", 1.25).put("count", 2);
        JSONObject local = new JSONObject().put("id", "0123456789abcdef").put("name", "work")
            .put("variant", "DEFAULT").put("accelerator", "").put("shape", "STANDARD")
            .put("busy", false).put("drive", "MOUNTED").put("path", "/content/custom");
        JSONObject remote = new JSONObject().put("id", "123456789abcdef0").put("name", JSONObject.NULL)
            .put("variant", "GPU").put("accelerator", "T4").put("shape", "HIGH_RAM")
            .put("busy", JSONObject.NULL).put("drive", "UNKNOWN").put("driveError", "TIMEOUT");
        JSONObject payload = new JSONObject().put("usage", usage)
            .put("sessions", new JSONArray().put(local).put(remote));
        ColabMonitor.Snapshot value = new ColabMonitor.Snapshot(payload);
        if (value.usage.count != 2 || value.usage.hourly != 1.25 || value.usage.balance != 12.5 ||
            value.sessions.size() != 2 || value.sessionsError != null) throw new AssertionError("sample");
        ColabMonitor.Session a = value.sessions.get(0), b = value.sessions.get(1);
        if (a.drive != ColabMonitor.DriveState.MOUNTED || !"/content/custom".equals(a.path) ||
            a.localBusy || b.name != null || b.localBusy != null || b.path != null ||
            b.drive != ColabMonitor.DriveState.UNKNOWN || b.driveError != ColabMonitor.Failure.TIMEOUT)
            throw new AssertionError("session status");
        try {
            value.sessions.clear();
            throw new AssertionError("mutable sessions");
        } catch (UnsupportedOperationException expected) {}
        value = new ColabMonitor.Snapshot(payload.put("usageError","RATE_LIMIT").put("usage",JSONObject.NULL));
        if (value.usage != null || value.usageError != ColabMonitor.Failure.RATE_LIMIT ||
            value.sessions.size() != 2) throw new AssertionError("partial success");
    }
    static void drain(Process p)throws Exception{
        new Thread(()->{try{read(p.getErrorStream());}catch(Exception ignored){}}).start();
        read(p.getInputStream());
    }
    static void read(InputStream in)throws Exception {
        BufferedReader r=new BufferedReader(new InputStreamReader(in,UTF_8));
        for(String s;(s=r.readLine())!=null;)if(!s.contains("https:"))System.out.println(s);
    }
    public static void main(String[] args)throws Exception{
        // app_process does not initialize providers like ActivityThread.
        Class.forName("android.security.keystore2.AndroidKeyStoreProvider")
            .getMethod("install").invoke(null);
        new DeviceTest().test();
        System.exit(0);
    }
}
