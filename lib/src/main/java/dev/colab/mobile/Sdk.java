package dev.colab.mobile;

import org.json.JSONObject;
import java.io.*;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** The private Android protocol has separate control, diagnostic and authorization channels. */
final class Sdk {
    private Sdk() {}
    static JSONObject args(String op, Object... pairs) throws Exception {
        JSONObject data = new JSONObject().put("op", op);
        for (int i = 0; i < pairs.length; i += 2) data.put((String)pairs[i], pairs[i+1]);
        return data;
    }

    static JSONObject call(Colab cli, JSONObject data) throws Exception {
        return call(cli, data, ColabMonitor.SILENT, null, 100);
    }

    interface Progress { void update(long completed, long total); }

    static JSONObject call(Colab cli, JSONObject data, Colab.Interaction ui,
                           Progress progress, int timeoutSeconds) throws Exception {
        return exchange(cli, data, ui, progress, timeoutSeconds, null);
    }

    interface Stream {
        void connected(OutputStream commands) throws IOException;
        void event(JSONObject event) throws Exception;
    }

    static JSONObject exchange(Colab cli, JSONObject data, Colab.Interaction ui, Progress progress,
                               int timeoutSeconds, Stream stream) throws Exception {
        Process child = cli.launch(ui, false, false, "_sdk");
        ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        ScheduledFuture<?> timeout = timer.schedule(() -> {child.destroyForcibly();}, timeoutSeconds, TimeUnit.SECONDS);
        Thread diagnostics = new Thread(() -> {
            try (InputStream in = child.getErrorStream()) {
                byte[] buffer = new byte[4096];
                while (in.read(buffer) >= 0) {} // Never forward arbitrary command output or credentials.
            } catch (IOException ignored) {}
        }, "colab-stderr");
        diagnostics.start();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(child.getInputStream(), UTF_8))) {
            OutputStream out = child.getOutputStream();
            out.write(data.toString().getBytes(UTF_8));
            out.write(10);
            out.flush();
            if (stream==null) out.close();
            else stream.connected(out);
            for (String row; (row = reader.readLine()) != null;) {
                JSONObject event = new JSONObject(row);
                if (stream!=null && event.has("event")) {
                    stream.event(event);
                    continue;
                }
                if (event.has("done")) {
                    if (progress != null) progress.update(event.getLong("done"), event.getLong("size"));
                    continue;
                }
                if (event.has("error")) throw new Session.Failure(event.getString("error"));
                if (child.waitFor() == 0) return event.getJSONObject("result");
                break;
            }
            throw new Session.Failure(timeout.isDone() ? "TIMEOUT" : "DISCONNECTED");
        } finally {
            timer.shutdownNow();
            if (child.isAlive()) child.destroyForcibly();
        }
    }
}
