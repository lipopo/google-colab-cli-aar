package dev.colab.demo;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import dev.colab.mobile.ColabMonitor;
import dev.colab.mobile.RuntimeMetrics;
import static android.Manifest.permission.POST_NOTIFICATIONS;

/** A bound view of the demo service. Closing this view leaves monitoring running. */
final class MonitorPanel implements ServiceConnection {
    private final Activity activity;
    private final Button badge;
    private MonitorService service;
    private AlertDialog dialog;
    private TextView time, usage, sessions;
    private Button toggle, refresh, permission;
    private Spinner intervals;
    private CheckBox metrics, alerts;
    private final int[] values = {15, 30, 60, 120, 300};
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            render();
            if (dialog != null && service != null) main.postDelayed(this, 5000);
        }
    };

    MonitorPanel(Activity activity, Button badge) {
        this.activity = activity;
        this.badge = badge;
    }

    void bind() {
        activity.bindService(new Intent(activity, MonitorService.class), this, Context.BIND_AUTO_CREATE);
    }

    void unbind() {
        main.removeCallbacks(tick);
        if (service != null) service.update = null;
        service = null;
        activity.unbindService(this);
    }

    void destroy() {
        if (dialog != null) dialog.dismiss();
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        service = ((MonitorService.LocalBinder)binder).service();
        service.update = this::render;
        if (service.stale()) service.refresh();
        main.removeCallbacks(tick);
        tick.run();
    }
    @Override public void onServiceDisconnected(ComponentName name) {
        service = null;
        render();
    }

    void beforeLogout() {
        if (service != null && service.active()) service.stopMonitoring();
        else activity.stopService(new Intent(activity, MonitorService.class));
    }

    void afterCommand() {
        if (service != null) service.refresh();
    }

    private TextView text(LinearLayout parent, int size, boolean bold) {
        TextView v = new TextView(activity);
        v.setTextColor(0xff173455);
        v.setTextSize(size);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0,12,0,12);
        parent.addView(v);
        return v;
    }

    void show() {
        if (dialog != null) return;
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(activity.getResources().getDisplayMetrics().density * 22);
        body.setPadding(pad, pad/2, pad, pad/2);
        time = text(body, 13, false);
        usage = text(body, 17, true);
        sessions = text(body, 15, false);
        text(body, 13, false).setText("刷新间隔 · 每轮查询结束后计时");
        intervals = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item,
            new String[]{"15 秒","30 秒","1 分钟","2 分钟","5 分钟"});
        intervals.setAdapter(adapter);
        intervals.setSelection(2);
        if (service != null)
            for(int i=0; i<values.length; i++) if(values[i]==service.seconds) intervals.setSelection(i);
        body.addView(intervals);
        metrics = new CheckBox(activity);
        metrics.setText("采集已命名机器的硬件指标（占用 SSH 连接）");
        metrics.setTextColor(0xff173455);
        metrics.setChecked(service!=null && service.metrics);
        body.addView(metrics);
        alerts = new CheckBox(activity);
        alerts.setText("记录历史与提醒（余额 ≤ 5 CU、掉载、会话及任务变化，可额外使用 SSH）");
        alerts.setTextColor(0xff173455);
        alerts.setChecked(service!=null && service.alerts);
        body.addView(alerts);
        text(body, 13, false).setText("停止监控会保留云端会话。后台刷新中断时，可在应用设置中检查耗电管理或后台运行权限。");
        Button settings = new Button(activity);
        settings.setText("打开应用设置");
        settings.setOnClickListener(v -> {
            try {
                activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.getPackageName(), null)));
            } catch (ActivityNotFoundException | SecurityException e) {
                Toast.makeText(activity, "请从系统设置打开本应用的详情页", Toast.LENGTH_LONG).show();
            }
        });
        body.addView(settings);
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            permission = new Button(activity);
            permission.setText("允许显示监控通知");
            permission.setOnClickListener(v->activity.requestPermissions(new String[]{POST_NOTIFICATIONS}, 52));
            body.addView(permission);
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        dialog = new AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("运行时监控").setView(scroll).setPositiveButton("返回",null)
            .setNeutralButton("开始监控",null).setNegativeButton("立即刷新",null).create();
        dialog.setOnDismissListener(d->{dialog=null;main.removeCallbacks(tick);});
        dialog.show();
        toggle=dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
        refresh=dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
        toggle.setOnClickListener(v->{
            if(service==null)return;
            if(service.active()) service.stopMonitoring();
            else try {
                activity.startForegroundService(new Intent(activity, MonitorService.class)
                    .putExtra("alerts",alerts.isChecked()).putExtra("metrics",metrics.isChecked()).putExtra("interval",values[intervals.getSelectedItemPosition()]));
            } catch (IllegalStateException | SecurityException error) {
                Toast.makeText(activity, "系统限制了后台服务，请稍后重试", Toast.LENGTH_LONG).show();
            }
        });
        refresh.setOnClickListener(v->{if(service!=null) service.refresh();});
        tick.run();
    }

    private static String failure(ColabMonitor.Failure reason) {
        switch (reason) {
            case AUTH_REQUIRED: return "请重新登录";
            case NETWORK: return "网络不可用";
            case TIMEOUT: return "查询超时";
            case RATE_LIMIT: return "请求过于频繁";
            default: return "暂不可用";
        }
    }

    private static String drive(ColabMonitor.Session session) {
        switch (session.drive) {
            case MOUNTED: return "已挂载 " + session.path;
            case UNMOUNTED: return "未挂载";
            case UNAVAILABLE: return "已挂载但无法访问";
            default: return session.driveError == null ? "未知" : "未知 · " + failure(session.driveError);
        }
    }

    private static String gib(Long bytes) {
        return bytes==null ? "—" : String.format(Locale.ROOT,"%.1f GiB",bytes/1073741824.0);
    }

    private static String percent(Double n) {
        return n==null ? "—" : String.format(Locale.ROOT,"%.1f%%",n);
    }

    private void render() {
        boolean active = service!=null && service.active();
        ColabMonitor.Snapshot data = active ? service.latest : null;
        badge.setText(!active ? "监控" : service.stale() ? "监控过期" : (data==null || data.sessionsError!=null
            ? "监控中" : "监控 · "+data.sessions.size()));
        if(dialog==null)return;
        if (permission != null && Build.VERSION.SDK_INT >= 33 &&
            activity.checkSelfPermission(POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            permission.setVisibility(View.GONE);
        toggle.setEnabled(service!=null);
        toggle.setText(active?"停止监控":"开始监控");
        refresh.setVisibility(active?View.VISIBLE:View.GONE);
        intervals.setEnabled(!active);
        metrics.setEnabled(!active);
        alerts.setEnabled(!active);
        if(active) {
            metrics.setChecked(service.metrics);
            alerts.setChecked(service.alerts);
        }
        if(data==null) {
            time.setText(active?"正在查询…":"监控未开启");
            usage.setText("算力余额 · 每小时消耗");
            sessions.setText("开启后可查看活动会话、硬件和每个会话的 Drive 挂载状态。");
            return;
        }
        String stamp = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date(data.timestampMillis));
        String history = service.lastGapSeconds > 0 ? "\n上次延迟时，两次更新相隔 "+service.lastGapSeconds+" 秒" : "";
        time.setText(stamp+" · 第 "+service.samples+" 次更新"+(service.stale()?" · 数据已过期":"")+history);
        ColabMonitor.Usage u=data.usage;
        usage.setText(u==null ? "用量 · "+failure(data.usageError) :
            String.format(Locale.ROOT,"余额 %.2f CU  ·  %.2f CU/小时\n计费统计中的实例数 %d",u.balance,u.hourly,u.count));
        if(u!=null && u.estimatedHours()!=null)
            usage.append(String.format(Locale.ROOT,"\n按当前速率约可用 %.1f 小时",u.estimatedHours()));
        if(service.latestAlert!=null) time.append("\n最近提醒 · "+service.latestAlert);
        StringBuilder list=new StringBuilder();
        if(data.sessionsError!=null)list.append("会话 · ").append(failure(data.sessionsError));
        else if(data.sessions.isEmpty())list.append("暂无活动会话");
        for(ColabMonitor.Session item:data.sessions) {
            if(list.length()>0)list.append("\n\n");
            list.append(item.name!=null?item.name:"远端 "+item.id.substring(0,8)).append(" · ")
                .append("DEFAULT".equals(item.variant)?"CPU":item.variant+" "+item.accelerator)
                .append(" · ").append(item.shape);
            if(Boolean.TRUE.equals(item.localBusy))list.append(" · 本地任务中");
            list.append("\nDrive  ").append(drive(item));
            RuntimeMetrics m = item.metrics;
            if (item.metricsError != null) list.append("\n硬件 · ").append(failure(item.metricsError));
            if (m != null) {
                list.append("\nCPU ").append(m.cores).append(" 核 · ").append(percent(m.cpuPercent))
                    .append(" · 内核 ").append(m.kernel)
                    .append("\n内存可用 ").append(gib(m.availableBytes)).append(" / ").append(gib(m.memoryBytes))
                    .append("\n磁盘可用 ").append(gib(m.freeBytes)).append(" / ").append(gib(m.diskBytes))
                    .append("\n↓ ").append(m.rxBytesPerSecond/1024).append("  ↑ ").append(m.txBytesPerSecond/1024)
                    .append(" KiB/s · 开机 ").append(m.uptimeSeconds/60).append(" 分钟");
                for(RuntimeMetrics.Gpu gpu:m.gpus)
                    list.append("\n").append(gpu.name).append(" ").append(percent(gpu.percent))
                        .append(" · 显存 ").append(gib(gpu.usedBytes)).append(" / ").append(gib(gpu.totalBytes));
            }
        }
        sessions.setText(list);
    }
}
