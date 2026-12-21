package dev.colab.mobile;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.json.*;

/** Paths are relative to /content, or absolute within it. No implicit directory deletion. */
public final class RemoteFiles {
    public interface Progress { void update(long completedBytes, long totalBytes); }
    public static final class Entry {
        public final String name, path;
        public final boolean directory;
        public final long size, modifiedMillis;
        Entry(JSONObject data) throws Exception {
            name = data.getString("name");
            if (name.isEmpty() || name.contains("/") || name.equals(".") || name.equals(".."))
                throw new IOException("Unsafe directory entry");
            path = data.getString("path");
            directory = data.getBoolean("directory");
            size = data.getLong("size");
            modifiedMillis = data.getLong("modified");
        }
    }

    private final Session session;
    RemoteFiles(Session session) { this.session = session; }

    public List<Entry> list(String path) throws Exception { return search(path,null); }
    public List<Entry> search(String path, String glob) throws Exception {
        JSONArray rows = session.call("fileList","path",path,"pattern",glob).getJSONArray("files");
        List<Entry> result = new ArrayList<>();
        for (int i=0; i<rows.length(); i++) result.add(new Entry(rows.getJSONObject(i)));
        return Collections.unmodifiableList(result);
    }
    public void mkdir(String path) throws Exception { session.call("fileMkdir","path",path); }
    public void delete(String path) throws Exception { session.call("fileDelete","path",path); }
    public String readText(String path) throws Exception { return session.call("fileRead","path",path).getString("text"); }
    public void writeText(String path, String text, boolean replace) throws Exception {
        session.call("fileWrite","path",path,"text",text,"replace",replace);
    }
    public void rename(String from, String to) throws Exception {
        session.call("fileRename","path",from,"target",to);
    }
    public void zip(String from, String to) throws Exception { session.call("fileZip","path",from,"target",to); }
    public void unzip(String from, String to) throws Exception { session.call("fileUnzip","path",from,"target",to); }

    private String transfer(String op, File local, String path, boolean replace, Progress listener) throws Exception {
        JSONObject request = session.request(op, "local",local.getAbsolutePath(),"path",path,"replace",replace);
        return Sdk.call(session.cli, request, ColabMonitor.SILENT,
                listener == null ? null : listener::update, 3700).getString("sha256");
    }
    public String upload(File local, String remote, boolean replace, Progress progress) throws Exception {
        if (!local.isFile()) throw new FileNotFoundException();
        return transfer("fileUpload",local,remote,replace,progress);
    }
    public String download(String remote, File local, boolean replace, Progress progress) throws Exception {
        return transfer("fileDownload",local,remote,replace,progress);
    }

    /** Recursive one-way copy. Never removes extra files. Per-file progress resets for each file. */
    public void uploadTree(File local, String remote, boolean replace, Progress progress) throws Exception {
        if (Files.isSymbolicLink(local.toPath())) throw new IOException("Symbolic link");
        File[] children = local.listFiles();
        if (children == null) throw new IOException("Cannot list source directory");
        mkdir(remote);
        for (File child : children) {
            if (Files.isSymbolicLink(child.toPath()) || child.getName().startsWith(".colab-part-")) continue;
            String target = remote + "/" + child.getName();
            if (child.isDirectory()) uploadTree(child,target,replace,progress);
            else upload(child,target,replace,progress);
        }
    }
    public void downloadTree(String remote, File local, boolean replace, Progress progress) throws Exception {
        if (Files.isSymbolicLink(local.toPath())) throw new IOException("Symbolic link");
        Files.createDirectories(local.toPath());
        for (Entry entry : list(remote)) {
            File target = new File(local,entry.name);
            String path = remote + "/" + entry.name;
            if (entry.directory) downloadTree(path,target,replace,progress);
            else download(path,target,replace,progress);
        }
    }
}
