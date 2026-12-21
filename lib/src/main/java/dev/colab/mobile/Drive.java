package dev.colab.mobile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Blocking Google Drive operations. Call on a worker thread. */
public final class Drive {
    private final Colab cli;
    private final Colab.Interaction ui;
    private final String path;

    Drive(Colab cli, Colab.Interaction ui, String path) {
        this.cli = cli;
        this.ui = Objects.requireNonNull(ui);
        this.path = Objects.requireNonNull(path);
    }

    public Drive at(String path) { return new Drive(cli, ui, path); }
    public void mount(String session) throws Exception { execute("mount", session); }
    public void unmount(String session) throws Exception { execute("unmount", session); }
    public void remount(String session) throws Exception { execute("remount", session); }
    public void createAndMount(String session) throws Exception { execute("create", session); }

    /** Returns false only for a verified unmounted runtime. Other failures throw. */
    public boolean isMounted(String session) throws Exception {
        return execute("status", session) == 0;
    }

    private int execute(String action, String session) throws Exception {
        if (session == null || session.trim().isEmpty())
            throw new IllegalArgumentException("Drive requires a session name");
        Process child = cli.launch(ui, false, true, "drive", action, "--session=" + session, "--path=" + path);
        try (InputStream stream = child.getInputStream()) {
            child.getOutputStream().close();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = stream.read(buf)) != -1;) {
                if (output.size() < 16384) output.write(buf, 0, n);
            }
            int result = child.waitFor();
            if (result != 0 && !(result == 3 && action.equals("status")))
                throw new IOException("Drive " + action + " (" + result + "): " +
                                      new String(output.toByteArray(), UTF_8).trim());
            return result;
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }
}
