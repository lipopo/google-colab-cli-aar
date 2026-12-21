package dev.colab.mobile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static java.nio.charset.StandardCharsets.UTF_8;

/** One serial poller per subscription. No Activity or interactive sign-in required. */
public final class ColabMonitor implements AutoCloseable {
    public enum DriveState { MOUNTED, UNMOUNTED, UNAVAILABLE, UNKNOWN }
    public enum Failure { AUTH_REQUIRED, NETWORK, TIMEOUT, RATE_LIMIT, UNAVAILABLE }
    public interface Listener {
        /** Called on the sampling thread. Post UI changes to the main thread. */
        void onSnapshot(Snapshot value);
    }

    public static final class Usage {
        public final double balance, hourly;
        public final int count;
        /** Constant-rate estimate for the account, not a guarantee of remaining VM lifetime. */
        public Double estimatedHours() { return hourly > 0 && balance >= 0 ? balance / hourly : null; }
        private Usage(JSONObject data) throws JSONException {
            balance = data.getDouble("balance");
            hourly = data.getDouble("hourly");
            count = data.getInt("count");
        }
    }

    public static final class Session {
        /** Opaque stable endpoint identifier. Name and localBusy are null for remote-only sessions. */
        public final String id, name, variant, accelerator, shape;
        public final Boolean localBusy;
        public final DriveState drive;
        public final String path;
        public final Failure driveError, metricsError;
        public final RuntimeMetrics metrics;

        private Session(JSONObject data) throws JSONException {
            id = data.getString("id");
            name = data.isNull("name") ? null : data.getString("name");
            variant = data.getString("variant");
            accelerator = data.getString("accelerator");
            shape = data.getString("shape");
            localBusy = data.isNull("busy") ? null : data.getBoolean("busy");
            drive = DriveState.valueOf(data.getString("drive"));
            path = data.isNull("path") ? null : data.getString("path");
            driveError = failure(data, "driveError");
            metricsError = failure(data, "metricsError");
            metrics = data.isNull("metrics") ? null : new RuntimeMetrics(data.getJSONObject("metrics"));
        }
    }

    public static final class Snapshot {
        public final long timestampMillis = System.currentTimeMillis();
        /** Null if usageError is set. */
        public final Usage usage;
        /** Empty on failure. Check sessionsError before interpreting an empty list. */
        public final List<Session> sessions;
        public final Failure usageError, sessionsError;

        Snapshot(JSONObject data) throws JSONException {
            usageError = failure(data, "usageError");
            sessionsError = failure(data, "sessionsError");
            usage = usageError == null ? new Usage(data.getJSONObject("usage")) : null;
            List<Session> entries = new ArrayList<>();
            if (sessionsError == null) {
                JSONArray rows = data.getJSONArray("sessions");
                for (int i=0; i<rows.length(); i++) entries.add(new Session(rows.getJSONObject(i)));
            }
            sessions = Collections.unmodifiableList(entries);
        }

        Snapshot(Failure error) {
            usageError = sessionsError = error;
            usage = null;
            sessions = Collections.emptyList();
        }
    }

    private static Failure failure(JSONObject data, String key) throws JSONException {
        return data.isNull(key) ? null : Failure.valueOf(data.getString(key));
    }

    static final Colab.Interaction SILENT = new Colab.Interaction() {
        public String authorize(String url) { return null; }
        public boolean browse(String url) { return false; }
        public void edit(File file) { throw new UnsupportedOperationException(); }
    };

    private final boolean metrics;
    private final Colab cli;
    private final long intervalSeconds;
    private final Listener listener;
    // A second worker handles the deadline even when the CLI stops writing.
    private final ScheduledThreadPoolExecutor pool = new ScheduledThreadPoolExecutor(2);
    private volatile Snapshot latest;
    private Process current;
    private ScheduledFuture<?> scheduled;
    private boolean closed, running, pending;

    ColabMonitor(Colab cli, long intervalSeconds, Listener listener) {
        this(cli, intervalSeconds, listener, false);
    }

    ColabMonitor(Colab cli, long intervalSeconds, Listener listener, boolean metrics) {
        this.metrics = metrics;
        if (intervalSeconds < 5) throw new IllegalArgumentException("Minimum interval: 5 seconds");
        this.cli = cli;
        this.intervalSeconds = intervalSeconds;
        this.listener = Objects.requireNonNull(listener);
        pool.setRemoveOnCancelPolicy(true);
    }

    public Snapshot latest() { return latest; }

    /** Start now, or coalesce further requests into one follow-up while a poll is running. */
    public synchronized void refresh() {
        if (closed) return;
        if (running) { pending = true; return; }
        if (scheduled != null && !scheduled.cancel(false)) return;
        scheduled = pool.schedule(this::poll, 0, TimeUnit.SECONDS);
    }

    private void poll() {
        synchronized (this) {
            if (closed || running) return;
            scheduled = null;
            running = true;
        }
        try {
            Snapshot value = read();
            synchronized (this) {
                if (closed) return;
                latest = value;
            }
            listener.onSnapshot(value);
        } finally {
            synchronized (this) {
                running = false;
                if (!closed) {
                    scheduled = pool.schedule(this::poll, pending ? 0 : intervalSeconds, TimeUnit.SECONDS);
                    pending = false;
                }
            }
        }
    }

    Snapshot read() { return read(null); }

    Snapshot read(String only) {
        Process child = null;
        ScheduledFuture<?> deadline = null;
        AtomicBoolean timedOut = new AtomicBoolean();
        try {
            child = only != null ? cli.launch(SILENT, false, true, "snapshot", "--metrics", "--only="+only)
                            : metrics ? cli.launch(SILENT, false, true, "snapshot", "--metrics")
                            : cli.launch(SILENT, false, true, "snapshot");
            final Process process = child;
            synchronized (this) {
                if (closed) return new Snapshot(Failure.UNAVAILABLE);
                current = child;
                deadline = pool.schedule(() -> {
                    timedOut.set(true);
                    process.destroyForcibly();
                }, 60, TimeUnit.SECONDS);
            }
            child.getOutputStream().close();
            String payload = null;
            try (BufferedReader in = new BufferedReader(new InputStreamReader(child.getInputStream(), UTF_8))) {
                for (String line; (line = in.readLine()) != null;)
                    if (line.startsWith("{")) payload = line;
            }
            if (child.waitFor() == 0 && payload != null)
                return new Snapshot(new JSONObject(payload));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // Never expose a CLI traceback, URL or token in an observation.
        } finally {
            if (deadline != null) deadline.cancel(false);
            if (child != null && child.isAlive()) child.destroyForcibly();
            synchronized (this) { current = null; }
        }
        return new Snapshot(timedOut.get() ? Failure.TIMEOUT : Failure.UNAVAILABLE);
    }

    /** Cancels the local sample only. Remote sessions and mounts are never stopped. */
    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        if (current != null && current.isAlive()) current.destroyForcibly();
        pool.shutdownNow();
    }
}
