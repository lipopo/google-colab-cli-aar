package dev.colab.mobile;

import java.io.IOException;
import org.json.JSONObject;

/** A handle bound to a particular VM. Never follows a recycled name. */
public final class Session {
    public static final class Failure extends IOException {
        public final String code;
        Failure(String code) { super(code); this.code = code; }
    }

    final Colab cli;
    Session(Colab cli, ColabMonitor.Session s) {
        this.cli=cli; id=s.id; name=s.name; variant=s.variant; accelerator=s.accelerator; shape=s.shape;
    }
    public final String id, name, variant, accelerator, shape;
    Session(Colab cli, JSONObject data) throws Exception {
        this.cli = cli;
        id = data.getString("id");
        if (!id.matches("[a-f0-9]{16}")) throw new Failure("INVALID_ID");
        name = data.isNull("name") ? null : data.getString("name");
        variant = data.getString("variant");
        accelerator = data.getString("accelerator");
        shape = data.getString("shape");
    }
    JSONObject request(String op, Object... args) throws Exception {
        return Sdk.args(op, args).put("id", id);
    }
    JSONObject call(String op, Object... args) throws Exception {
        return Sdk.call(cli, request(op, args));
    }
    public Environment.Report restoreEnvironment(Colab.Interaction ui, String gitToken,
            java.util.Map<String,String> variables, Environment.Listener listener) throws Exception {
        return cli.templates().load(cli.history().get(id).template).prepare(this, ui, gitToken, variables, listener);
    }
    public Notebook openNotebook(java.io.File local) throws Exception { return Notebook.open(local).bind(this); }
    public Notebook openNotebook(String remote) throws Exception { return Notebook.remote(this,remote); }
    public RemoteFiles files() { return new RemoteFiles(this); }
    public GitHub github(String repo, String path) { return new GitHub(this, repo, path); }
    public HuggingFace huggingFace() { return new HuggingFace(this); }
    public Jobs jobs() { return new Jobs(this); }
    /** For a policy dedicated to this session only. Account usage remains global. */
    public ColabMonitor.Snapshot snapshot() {
        try (ColabMonitor monitor = new ColabMonitor(cli,60,ignored -> {},true)) {
            return monitor.read(id);
        }
    }
    public RuntimeMetrics metrics() throws Exception { return new RuntimeMetrics(call("metrics")); }
    /** Give an unnamed remote session a local CLI name. */
    public Session attach(String name) throws Exception { return new Session(cli, call("attach", "name", name)); }
    public void restartKernel() throws Exception { call("restart"); }
    public void stop() throws Exception {
        call("stop");
        try { cli.history().ended(id,System.currentTimeMillis()); }
        catch (Exception ignored) {}
    }
}
