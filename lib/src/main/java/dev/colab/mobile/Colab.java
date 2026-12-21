package dev.colab.mobile;

import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import org.json.JSONArray;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.*;
import java.util.zip.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Call start on a worker thread. Drain both process streams and close stdin at EOF. */
public final class Colab {
    public static final String SDK_VERSION = "2.0.0";
    public interface Interaction {
        // Called on a worker thread. Return null on cancellation.
        String authorize(String url) throws Exception;
        boolean browse(String url) throws Exception;
        void edit(File file) throws Exception;
        /** Open the supplied Google URL and wait for explicit user confirmation. */
        default boolean authorizeDrive(String url) throws Exception { return false; }
        /** Return an index or -1 to cancel. With no sessions, 0 approves creating a CPU VM. */
        default int selectDriveSession(String action, String[] sessions) throws Exception { return -1; }
    }

    private final Context app;
    private final File home;
    final LocalStore store;
    public Colab(Context context) {
        app = context.getApplicationContext();
        home = new File(app.getNoBackupFilesDir(), "colab");
        store = new LocalStore(home);
    }

    public File workspace() {
        File dir = new File(home, "work");
        dir.mkdirs();
        return dir;
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[32768];
        for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
    }

    // The first supported device ABI may differ from the host app ABI.
    // Read the executable selected by Android's package manager instead.
    private static String installedAbi(String bin) throws IOException {
        File launcher = new File(bin, "libcolab.so");
        if (!launcher.canExecute()) {
            throw new IOException("Missing executable " + launcher
                    + ". Check ABI filters and set jniLibs.useLegacyPackaging = true");
        }
        byte[] header = new byte[20];
        try (DataInputStream in = new DataInputStream(new FileInputStream(launcher))) {
            in.readFully(header);
        }
        if (header[0] != 127 || header[1] != 'E' || header[2] != 'L'
                || header[3] != 'F' || header[5] != 1) throw new IOException("Invalid ELF");
        switch ((header[18] & 255) | ((header[19] & 255) << 8)) {
            case 183: return "arm64-v8a";
            case 40: return "armeabi-v7a";
            case 62: return "x86_64";
            case 3: return "x86";
            default: throw new IOException("Unsupported Colab ABI");
        }
    }

    private void extract(String name, Path tmp) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(
                app.getAssets().open("colab/" + name + ".zip")))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) {
                Path file = tmp.resolve(e.getName()).normalize();
                if (!file.startsWith(tmp)) throw new IOException("Invalid asset");
                Files.createDirectories(file.getParent());
                try (OutputStream out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
                    copy(zip, out);
                }
                if (file.toString().endsWith(".so")) file.toFile().setReadOnly();
            }
        }
    }

    private Path install(String abi) throws IOException {
        synchronized (Colab.class) {
            String hash;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    app.getAssets().open("colab/" + abi + ".sha256"), UTF_8))) {
                hash = r.readLine();
            }
            Path base = app.getCodeCacheDir().toPath();
            Path root = base.resolve("colab-" + hash);
            if (Files.isDirectory(root)) return root;
            Path tmp = Files.createTempDirectory(base, "py-");
            extract("common", tmp);
            extract(abi, tmp);
            return Files.move(tmp, root, StandardCopyOption.ATOMIC_MOVE);
        }
    }

    public Process start(Interaction ui, boolean interactive, String... argv) throws Exception {
        return launch(ui, interactive, false, argv);
    }

    public RuntimeHistory history() { return new RuntimeHistory(store); }

    public Templates templates() { return new Templates(store); }

    public SessionManager sessions() { return new SessionManager(this); }

    public Drive drive(Interaction ui) { return new Drive(this, ui, "/content/drive"); }

    /** Blocking, non-interactive sample. Call on a worker thread. */
    public ColabMonitor.Snapshot snapshot() { return snapshot(false); }

    public ColabMonitor.Snapshot snapshot(boolean metrics) {
        try (ColabMonitor monitor = new ColabMonitor(this, 60, ignored -> {}, metrics)) {
            return monitor.read();
        }
    }

    /** Sample immediately, then after each interval. Keep and close the returned handle. */
    public ColabMonitor monitor(long intervalSeconds, ColabMonitor.Listener listener) {
        return monitor(intervalSeconds, false, listener);
    }

    /** Hardware sampling runs independent SSH probes only for locally named sessions. */
    public ColabMonitor monitor(long intervalSeconds, boolean metrics, ColabMonitor.Listener listener) {
        ColabMonitor monitor = new ColabMonitor(this, intervalSeconds, listener, metrics);
        monitor.refresh();
        return monitor;
    }

    Process launch(Interaction ui, boolean interactive, boolean mergeStreams, String... argv) throws Exception {
        String bin = app.getApplicationInfo().nativeLibraryDir;
        Path root = install(installedAbi(bin));
        List<String> args = new ArrayList<>(Arrays.asList(bin+"/libcolab.so","-BPu","-m","mobile"));
        Collections.addAll(args, argv);
        ProcessBuilder pb = new ProcessBuilder(args).directory(workspace()).redirectErrorStream(mergeStreams);
        Map<String,String> env = pb.environment();
        env.put("HOME", home.toString());
        env.put("TMPDIR", app.getCacheDir().toString());
        env.put("SHELL","/system/bin/sh");
        env.put("PYTHONHOME",root.toString());
        env.put("PYTHONPATH",root+"/packages");
        env.put("PYTHONUTF8","1");
        env.put("LD_LIBRARY_PATH",bin+":"+root+"/ssh");
        env.put("SSL_CERT_FILE",root+"/packages/certifi/cacert.pem");
        env.put("CRYPTOGRAPHY_OPENSSL_NO_LEGACY","1");
        env.put("NO_COLOR","1");
        env.put("COLUMNS","76");
        if (interactive) env.put("COLAB_INTERACTIVE","1");
        String name = "colab-" + UUID.randomUUID();
        env.put("COLAB_BRIDGE",name);
        LocalServerSocket server = new LocalServerSocket(name);
        Process child;
        try { child = pb.start(); }
        catch (IOException ex) { server.close(); throw ex; }
        Thread listener = new Thread(() -> {
            while (child.isAlive()) {
                try (LocalSocket s = server.accept()) {
                    if (s.getPeerCredentials().getUid() != android.os.Process.myUid()) continue;
                    s.setSoTimeout(5000);
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    copy(s.getInputStream(),bytes);
                    String[] parts = bytes.toString("UTF-8").split("\n",2);
                    String result = handle(ui,parts[0],parts[1]);
                    if (result != null) s.getOutputStream().write(("+"+result).getBytes(UTF_8));
                } catch (Exception ex) {
                    if (!child.isAlive() || Thread.currentThread().isInterrupted()) break;
                }
            }
        },"colab-interaction");
        listener.start();
        new Thread(() -> {
            try { child.waitFor(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally {
                listener.interrupt();
                try { server.close(); } catch (IOException ignored) {}
            }
        },"colab-monitor").start();
        return child;
    }

    private String handle(Interaction ui, String op, String value) throws Exception {
        switch (op) {
            case "oauth": return ui.authorize(value);
            case "drive-consent": return ui.authorizeDrive(value) ? "ok" : "cancel";
            case "drive-select":
                JSONArray request = new JSONArray(value);
                JSONArray names = request.getJSONArray(1);
                String[] sessions = new String[names.length()];
                for (int i=0; i<sessions.length; i++) sessions[i] = names.getString(i);
                return Integer.toString(ui.selectDriveSession(request.getString(0), sessions));
            case "browse": return ui.browse(value) ? "ok" : "";
            case "edit":
                File file = new File(value).getCanonicalFile();
                if (!app.getCacheDir().getCanonicalFile().equals(file.getParentFile()))
                    throw new IOException("Invalid editor path");
                ui.edit(file);
                return "";
            default: return token(op, value);
        }
    }

    private String token(String op, String value) throws Exception {
        synchronized (Colab.class) {
            Path file = home.toPath().resolve("oauth.enc");
            if ("delete".equals(op)) return Files.deleteIfExists(file) ? "ok" : "";
            if ("get".equals(op) && !Files.exists(file)) return "";
            String alias = "dev.colab.mobile.oauth";
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (!ks.containsAlias(alias)) {
                KeyGenerator gen = KeyGenerator.getInstance("AES","AndroidKeyStore");
                gen.init(new KeyGenParameterSpec.Builder(alias,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
                gen.generateKey();
            }
            java.security.Key key = ks.getKey(alias,null);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            if ("get".equals(op)) {
                byte[] b = Files.readAllBytes(file);
                cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,b,0,12));
                return new String(cipher.doFinal(b,12,b.length-12),UTF_8);
            }
            if (!"save".equals(op)) throw new IOException("Unknown action");
            cipher.init(Cipher.ENCRYPT_MODE,key);
            Path tmp = Files.createTempFile(home.toPath(),"oauth",".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                out.write(cipher.getIV());
                out.write(cipher.doFinal(value.getBytes(UTF_8)));
            }
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return "ok";
        }
    }
}
