package dev.colab.demo;

import android.app.*;
import android.content.Intent;
import android.os.*;
import dev.colab.mobile.Colab;
import dev.colab.mobile.ColabMonitor;
import dev.colab.mobile.RuntimeManager;

/** The demo owns the notification and the background lifetime, not the AAR. */
public final class MonitorService extends Service {
    private static final String CHANNEL = "runtime-monitor";
    private static final int ID = 71;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LocalBinder binder = new LocalBinder();
    private ColabMonitor monitor;
    private int generation;
    boolean metrics, alerts;
    String latestAlert;
    int seconds = 60;
    int samples;
    long lastGapSeconds;
    ColabMonitor.Snapshot latest;
    Runnable update;

    final class LocalBinder extends Binder {
        MonitorService service() { return MonitorService.this; }
    }

    @Override public IBinder onBind(Intent intent) { return binder; }
    boolean active() { return monitor != null; }
    void refresh() { if (active()) monitor.refresh(); }
    private long lateByInterval(long now) {
        if (latest == null) return 0;
        long elapsed = now - latest.timestampMillis;
        return elapsed > (seconds + 60L) * 1000 ? elapsed / 1000 : 0;
    }
    boolean stale() { return lateByInterval(System.currentTimeMillis()) > 0; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL, "运行时监控", NotificationManager.IMPORTANCE_LOW));
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
            new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE);
        PendingIntent end = PendingIntent.getService(this, 1,
            new Intent(this, MonitorService.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        String text = "正在查询用量、会话与 Google Drive";
        if (latest != null) {
            // Keep sensitive account details and runtime names out of notifications.
            text = latest.sessionsError == null ? latest.sessions.size()+" 个活动会话" : "会话查询失败";
            if (latest.usageError != null) text += " · 用量暂不可用";
            text += " · 点击查看详情";
        }
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync)
            .setWhen(latest == null ? System.currentTimeMillis() : latest.timestampMillis).setShowWhen(true)
            .setContentTitle("Colab 监控中").setContentText(text).setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(new Notification.Action.Builder(null, "停止监控", end).build()).build();
    }

    private void alert(RuntimeManager.Event event) {
        String label;
        switch (event.kind) {
            case LOW_BALANCE: label="算力余额偏低"; break;
            case SESSION_ENDED: label="会话已从活动列表消失"; break;
            case DRIVE_LOST: label="Drive 已卸载或不可访问"; break;
            case IDLE: label="运行时可能已空闲 15 分钟"; break;
            case JOB_SUCCEEDED: label="任务已完成"; break;
            case JOB_FAILED: label="任务失败"; break;
            case JOB_CANCELLED: label="任务已取消"; break;
            case JOB_LOST: label="任务所在会话已消失"; break;
            case QUERY_FAILED: latestAlert="任务或历史记录更新失败"; return;
            default: return;
        }
        latestAlert=label;
        PendingIntent open = PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        getSystemService(NotificationManager.class).notify(100+event.kind.ordinal(),
            new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Colab 提醒").setContentText(label).setAutoCancel(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).build());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "stop".equals(intent.getAction())) {
            stopMonitoring();
            return START_NOT_STICKY;
        }
        int interval = Math.max(5, intent.getIntExtra("interval", 60));
        if (active() && interval == seconds) return START_NOT_STICKY;
        reset();
        metrics = intent.getBooleanExtra("metrics",false);
        alerts = intent.getBooleanExtra("alerts",false);
        seconds = interval;
        startForeground(ID, notification());
        final int ticket = generation;
        Colab cli = new Colab(this);
        RuntimeManager manager = alerts ? new RuntimeManager(cli,5,900) : null;
        monitor = cli.monitor(interval, metrics, value -> {
            main.post(() -> {
                if (ticket != generation) return;
                long gap = lateByInterval(value.timestampMillis);
                if (gap > 0) lastGapSeconds = gap;
                latest = value;
                samples++;
                getSystemService(NotificationManager.class).notify(ID, notification());
                if (update != null) update.run();
            });
            if (manager!=null) for (RuntimeManager.Event event:manager.observe(value)) {
                main.post(()->{
                    if (ticket == generation) {
                        alert(event);
                        if (update!=null) update.run();
                    }
                });
            }
        });
        if (update != null) update.run();
        return START_NOT_STICKY;
    }

    private void reset() {
        generation++;
        if (monitor != null) monitor.close();
        monitor = null;
        latest = null;
        latestAlert = null;
        samples = 0;
        lastGapSeconds = 0;
    }

    void stopMonitoring() {
        reset();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if (update != null) update.run();
    }

    @Override public void onTimeout(int startId, int fgsType) { stopMonitoring(); }
    @Override public void onDestroy() { reset(); super.onDestroy(); }
}
