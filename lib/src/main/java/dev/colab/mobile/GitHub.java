package dev.colab.mobile;

import java.util.Arrays;
import org.json.*;

/** Explicit operations in a trusted runtime. Do not use tokens with untrusted code. */
public final class GitHub {
    private final Session session;
    private final String repo, path;

    GitHub(Session session, String repo, String path) {
        this.session = session;
        this.repo = repo;
        this.path = path;
    }

    private String git(String op, String token, Object... args) throws Exception {
        JSONObject request = session.request(op,args).put("repo",repo).put("path",path).put("token",token);
        return Sdk.call(session.cli, request, ColabMonitor.SILENT, null, 3700).getString("revision");
    }
    public String cloneRepo(String token) throws Exception { return git("gitClone", token); }
    public String pull(String token) throws Exception { return git("gitPull", token); }
    public String push(String token) throws Exception { return git("gitPush", token); }
    public String commit(String author, String email, String message, String... paths) throws Exception {
        return git("gitCommit",null,"author",author,"email",email,"message",message,
                "paths",new JSONArray(Arrays.asList(paths)));
    }
}
