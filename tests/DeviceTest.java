package dev.colab.mobile;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Independent Android smoke test. No Google account or VM is used. */
public class DeviceTest extends ContextWrapper implements Colab.Interaction {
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
        p=cli.start(this,false,"whoami");
        drain(p);
        if(p.waitFor()==0 || !oauth)throw new AssertionError("OAuth");
        System.out.println("PASS: received PKCE callback and cancelled before exchange");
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
