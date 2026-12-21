package dev.colab.mobile;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Mutable nbformat 4 document. Opening, editing and local saving never run code. */
public final class Notebook {
    public enum Type { CODE, MARKDOWN, RAW }
    public enum Result { SUCCEEDED, FAILED, INTERRUPTED }
    public interface Listener {
        /** Called on the execution thread. index is the zero-based document index. */
        void changed(int index, String event);
    }
    public static final class Cell {
        public final Type type;
        public final String source;
        public final Integer executionCount;
        /** Independent nbformat output objects, including all MIME data and tracebacks. */
        public final JSONArray outputs;
        private Cell(JSONObject row) throws JSONException {
            type=Type.valueOf(row.getString("cell_type").toUpperCase(Locale.ROOT));
            source=text(row.get("source"));
            executionCount=row.isNull("execution_count") ? null : row.getInt("execution_count");
            outputs=type==Type.CODE ? new JSONArray(row.getJSONArray("outputs").toString()) : new JSONArray();
        }
    }
    private static final int MAX_BYTES=32*1024*1024;
    private final JSONObject document;
    private final JSONArray rows;
    private File local;
    private Session session;
    private String remote;
    private boolean running, cancelling, dirty;
    private OutputStream commands;

    private Notebook(JSONObject data) throws Exception {
        if(data.getInt("nbformat")!=4 || data.getInt("nbformat_minor")<0)
            throw new IOException("Expected nbformat 4");
        document=data;
        data.getJSONObject("metadata");
        rows=data.getJSONArray("cells");
        for(int i=0;i<rows.length();i++) {
            JSONObject row=rows.getJSONObject(i);
            row.getJSONObject("metadata");
            cell(i);
        }
    }
    /** nbformat permits both a string and a list of string fragments. */
    public static String text(Object value) throws JSONException {
        if(value instanceof String) return (String)value;
        if(!(value instanceof JSONArray)) throw new JSONException("Expected text");
        JSONArray lines=(JSONArray)value;
        StringBuilder s=new StringBuilder();
        for(int i=0;i<lines.length();i++) s.append(lines.getString(i));
        return s.toString();
    }
    public static Notebook create() throws Exception {
        return new Notebook(new JSONObject().put("nbformat",4).put("nbformat_minor",5)
            .put("metadata",new JSONObject()).put("cells",new JSONArray()));
    }
    public static Notebook open(File file) throws Exception {
        if(!file.isFile() || Files.isSymbolicLink(file.toPath()) || file.length()>MAX_BYTES)
            throw new IOException("Expected a regular Notebook file up to 32 MiB");
        Notebook book=new Notebook(new JSONObject(new String(Files.readAllBytes(file.toPath()),UTF_8)));
        book.local=file.getAbsoluteFile();
        return book;
    }
    static Notebook remote(Session s,String path) throws Exception {
        Path directory=Files.createTempDirectory(s.cli.workspace().toPath(),"notebook-");
        File tmp=directory.resolve("copy.ipynb").toFile();
        try {
            s.files().download(path,tmp,false,null);
            Notebook book=open(tmp);
            book.local=null;
            book.remote=path;
            book.session=s;
            return book;
        } finally { clean(directory); }
    }
    private static void clean(Path directory) throws IOException {
        try(DirectoryStream<Path> files=Files.newDirectoryStream(directory)) {
            for(Path p:files) Files.deleteIfExists(p);
        }
        Files.deleteIfExists(directory);
    }
    private void editable() {
        if(running) throw new IllegalStateException("Notebook is running");
    }
    public synchronized Notebook bind(Session selected) {
        editable();
        if(remote!=null && !session.id.equals(selected.id)) throw new IllegalStateException("Remote file belongs to another VM");
        session=Objects.requireNonNull(selected);
        return this;
    }
    public synchronized boolean isDirty() { return dirty; }
    public synchronized int size() { return rows.length(); }
    public synchronized Cell cell(int index) throws JSONException { return new Cell(rows.getJSONObject(index)); }
    public synchronized List<Cell> cells() throws JSONException {
        List<Cell> result=new ArrayList<>();
        for(int i=0;i<size();i++) result.add(cell(i));
        return Collections.unmodifiableList(result);
    }
    public synchronized void insert(int index, Type type, String source) throws JSONException {
        editable();
        if(index<0 || index>size()) throw new IndexOutOfBoundsException();
        JSONObject row=new JSONObject().put("cell_type",type.name().toLowerCase(Locale.ROOT))
            .put("source",Objects.requireNonNull(source)).put("metadata",new JSONObject());
        if(document.getInt("nbformat_minor")>=5) row.put("id",UUID.randomUUID().toString());
        if(type==Type.CODE) clear(row);
        for(int i=size();i>index;i--) rows.put(i,rows.get(i-1));
        rows.put(index,row);
        dirty=true;
    }
    private static void clear(JSONObject row) throws JSONException {
        row.put("outputs",new JSONArray()).put("execution_count",JSONObject.NULL);
    }
    public synchronized void setSource(int index,String source) throws JSONException {
        editable();
        JSONObject row=rows.getJSONObject(index);
        if(Objects.requireNonNull(source).equals(text(row.get("source")))) return;
        row.put("source",source);
        if("code".equals(row.getString("cell_type"))) clear(row);
        dirty=true;
    }
    public synchronized void remove(int index) throws JSONException {
        editable();
        rows.getJSONObject(index);
        rows.remove(index);
        dirty=true;
    }
    public synchronized void clearOutputs() throws JSONException {
        editable();
        for(int i=0;i<size();i++) {
            JSONObject row=rows.getJSONObject(i);
            if("code".equals(row.getString("cell_type"))) clear(row);
        }
        dirty=true;
    }
    private byte[] encode() throws IOException {
        byte[] data=document.toString().getBytes(UTF_8);
        if(data.length>MAX_BYTES) throw new IOException("Notebook exceeds 32 MiB");
        return data;
    }
    /** Save to the original file. A remote document writes back to its original VM. */
    public synchronized void save() throws Exception {
        editable();
        if(remote!=null) {
            Path dir=Files.createTempDirectory(session.cli.workspace().toPath(),"notebook-");
            try {
                Path tmp=Files.write(dir.resolve("save.ipynb"),encode());
                session.files().upload(tmp.toFile(),remote,true,null);
                dirty=false;
            } finally { clean(dir); }
        } else {
            if(local==null) throw new IOException("Use saveAs for a new document");
            Path dest=local.toPath();
            Path tmp=Files.createTempFile(dest.getParent(),".notebook-",".tmp");
            try {
                Files.write(tmp,encode());
                Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                dirty=false;
            } finally { Files.deleteIfExists(tmp); }
        }
    }
    /** Create a new local copy and make it the current document. Never overwrite. */
    public synchronized void saveAs(File file) throws Exception {
        editable();
        Files.write(file.toPath(),encode(),StandardOpenOption.CREATE_NEW);
        local=file.getAbsoluteFile();
        remote=null;
        dirty=false;
    }

    public Result runCell(int index) throws Exception { return runCell(index,null); }
    public Result runCell(int index,Listener listener) throws Exception {
        if(index<0) throw new IndexOutOfBoundsException();
        return run(index,listener);
    }
    public Result runAll() throws Exception { return runAll(null); }
    public Result runAll(Listener listener) throws Exception { return run(-1,listener); }

    /** Signals the running kernel through the current process. Wait for the execution result. */
    public synchronized boolean interrupt() throws IOException {
        if(!running || cancelling) return false;
        cancelling=true;
        if(commands!=null) signal();
        return true;
    }
    private void signal() throws IOException { commands.write('!'); commands.flush(); }

    private Result run(int selected,Listener listener) throws Exception {
        JSONArray code=new JSONArray();
        synchronized(this) {
            editable();
            if(session==null) throw new IllegalStateException("Bind a session first");
            if(selected>=size()) throw new IndexOutOfBoundsException();
            for(int i=0;i<size();i++) {
                if(selected>=0 && selected!=i) continue;
                JSONObject row=rows.getJSONObject(i);
                if("code".equals(row.getString("cell_type")))
                    code.put(new JSONObject().put("index",i).put("source",text(row.get("source"))));
            }
            if(code.length()==0) {
                if(selected>=0) throw new IllegalArgumentException("Not a code cell");
                return Result.SUCCEEDED;
            }
            running=true;
        }
        try {
            Run events=new Run(listener);
            JSONObject result=Sdk.exchange(session.cli,session.request("notebook","cells",code),
                    ColabMonitor.SILENT,null,86400,events);
            if(result.getBoolean("interrupted")) return Result.INTERRUPTED;
            return events.failed ? Result.FAILED : Result.SUCCEEDED;
        } finally {
            synchronized(this) { commands=null; running=false; cancelling=false; }
        }
    }
    final class Run implements Sdk.Stream {
        private final Listener listener;
        private boolean failed, clearNext;
        private final Map<String,List<JSONObject>> displays=new HashMap<>();
        Run(Listener listener) { this.listener=listener; }
        public void connected(OutputStream out) throws IOException {
            synchronized(Notebook.this) {
                commands=out;
                if(cancelling) signal();
            }
        }
        public void event(JSONObject event) throws Exception {
            int i=event.getInt("index");
            String kind=event.getString("event");
            synchronized(Notebook.this) {
                JSONObject row=rows.getJSONObject(i);
                dirty=true;
                switch(kind) {
                    case "start": clear(row); clearNext=false; break;
                    case "count":
                    case "end":
                        if(!event.isNull("count")) row.put("execution_count",event.getInt("count"));
                        failed |= event.optBoolean("failed");
                        break;
                    case "clear":
                        clearNext=event.getBoolean("wait");
                        if(!clearNext) row.put("outputs",new JSONArray());
                        break;
                    case "output":
                    case "update":
                        JSONObject output=event.getJSONObject("output");
                        String id=event.isNull("display") ? null : event.getString("display");
                        if(kind.equals("update")) {
                            if(id!=null && displays.containsKey(id)) for(JSONObject old:displays.get(id))
                                old.put("data",output.get("data")).put("metadata",output.get("metadata"));
                        } else {
                            if(clearNext) row.put("outputs",new JSONArray());
                            clearNext=false;
                            row.getJSONArray("outputs").put(output);
                            if(id!=null) displays.computeIfAbsent(id,k->new ArrayList<>()).add(output);
                        }
                        break;
                    default: throw new IOException("Unknown Notebook event");
                }
            }
            if(listener!=null) listener.changed(i,kind);
        }
    }
}
