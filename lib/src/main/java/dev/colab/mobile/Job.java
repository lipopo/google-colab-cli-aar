package dev.colab.mobile;

import java.util.*;
import org.json.*;

public final class Job {
    public enum State { PENDING, RUNNING, SUCCEEDED, FAILED, CANCELLED, UNKNOWN, LOST }
    static boolean terminal(State state) {
        return state==State.SUCCEEDED || state==State.FAILED || state==State.CANCELLED || state==State.LOST;
    }
    public static final class Info {
        public final String id;
        public final State state;
        public final Integer exitCode;
        public final long createdMillis, updatedMillis;
        Info(JSONObject data) throws JSONException {
            id = data.getString("id");
            state = State.valueOf(data.getString("status"));
            exitCode = data.isNull("code") ? null : data.getInt("code");
            createdMillis = data.optLong("created");
            updatedMillis = data.optLong("updated");
        }
        public boolean finished() {
            return state == State.SUCCEEDED || state == State.FAILED || state == State.CANCELLED;
        }
    }
    public static final class Log {
        public final long nextOffset;
        public final byte[] bytes;
        private Log(JSONObject data) throws JSONException {
            nextOffset = data.getLong("offset");
            bytes = Base64.getDecoder().decode(data.getString("data"));
        }
    }

    private final Session session;
    public final String id;
    Job(Session session, String id) {
        if (!id.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("Invalid job id");
        this.session = session;
        this.id = id;
    }

    private Info remember(JSONObject payload) throws Exception {
        Info info=new Info(payload);
        if(!id.equals(info.id)) throw new Session.Failure("INVALID_JOB");
        session.cli.history().job(session.id,id,info.state);
        return info;
    }
    public Info submit(String remoteScript, String... args) throws Exception {
        return submitIn(".", Collections.emptyMap(), remoteScript, args);
    }
    public Info submitIn(String cwd, Map<String,String> environment, String remoteScript,
                         String... args) throws Exception {
        session.cli.history().job(session.id,id,State.UNKNOWN);
        return remember(session.call("jobSubmit", "job", id, "script", remoteScript,
                "cwd", cwd, "env", new JSONObject(environment), "args", new JSONArray(Arrays.asList(args))));
    }
    public Info status() throws Exception {
        try {
            return remember(session.call("jobStatus", "job", id));
        } catch (Session.Failure e) {
            if (!"LOST".equals(e.code)) throw e;
            return remember(new JSONObject().put("id",id).put("status","LOST"));
        }
    }
    /** Requests cancellation. Poll status() to confirm the terminal state. */
    public Info cancel() throws Exception { return remember(session.call("jobCancel", "job", id)); }
    /** Fetch a known artifact from the job workspace without overwriting a local file. */
    public String downloadOutput(String remotePath, java.io.File target, RemoteFiles.Progress progress) throws Exception {
        return session.files().download(remotePath, target, false, progress);
    }
    public Log logs(long byteOffset) throws Exception {
        if (byteOffset < 0) throw new IllegalArgumentException("Negative offset");
        return new Log(session.call("jobLog", "job", id, "offset", byteOffset));
    }
}
