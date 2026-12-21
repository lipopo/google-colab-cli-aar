package dev.colab.monitor;

import android.content.*;
import dev.colab.mobile.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** One private cache shared by the three widget sizes. Never stores OAuth data. */
final class Reading {
    static final long WINDOW = 6 * 60 * 60_000L;
    final SharedPreferences prefs;
    final JSONObject data;
    final JSONArray points, hosts;
    final boolean hidden, metrics, signed;
    final long usageAt, hostsAt;
    final int minutes, limit;

    Reading(Context c) {
        prefs = c.getSharedPreferences("monitor", Context.MODE_PRIVATE);
        JSONObject value;
        try { value = new JSONObject(prefs.getString("data", "{}")); }
        catch (JSONException e) { value = new JSONObject(); }
        data = value;
        signed = prefs.getBoolean("signed", false);
        hidden = prefs.getBoolean("hidden", false);
        metrics = prefs.getBoolean("metrics", false);
        minutes = prefs.getInt("minutes", 30);
        limit = prefs.getInt("limit", 10);
        usageAt = data.optLong("usageAt");
        hostsAt = data.optLong("hostsAt");
        points = array("points");
        hosts = array("hosts");
    }

    private JSONArray array(String key) {
        JSONArray a = data.optJSONArray(key);
        return a == null ? new JSONArray() : a;
    }

    void save(ColabMonitor.Snapshot s) throws JSONException {
        if (s.usageError == ColabMonitor.Failure.AUTH_REQUIRED ||
                s.sessionsError == ColabMonitor.Failure.AUTH_REQUIRED) {
            clear();
            return;
        }
        long t = s.timestampMillis;
        data.put("attempt",t);
        data.put("usageError", s.usageError == null ? null : s.usageError.name());
        data.put("hostsError", s.sessionsError == null ? null : s.sessionsError.name());
        if (s.usage != null) {
            data.put("balance", s.usage.balance).put("rate", s.usage.hourly).put("usageAt", t);
            // Keep one point per minute and discard future points after a clock change.
            JSONArray next = new JSONArray();
            for (int i=0; i<points.length(); i++) {
                long at = points.getJSONArray(i).getLong(0);
                if (at >= t-WINDOW && at/60000 < t/60000) next.put(points.get(i));
            }
            next.put(new JSONArray().put(t).put(s.usage.hourly));
            data.put("points", next);
        }
        if (s.sessionsError == null) {
            JSONArray list = new JSONArray();
            for (ColabMonitor.Session h : s.sessions) {
                JSONObject obj = new JSONObject().put("id", h.id).put("name", h.name)
                    .put("type", "NONE".equals(h.accelerator) ? "CPU" : h.accelerator)
                    .put("shape", h.shape).put("drive", h.drive.name());
                RuntimeMetrics m = h.metrics;
                if (m != null) {
                    obj.put("kernel", m.kernel).put("cpu", m.cpuPercent);
                    if (!m.gpus.isEmpty()) obj.put("gpu", m.gpus.get(0).percent);
                    if (m.availableBytes != null && m.memoryBytes > 0)
                        obj.put("ram", 100.0*(m.memoryBytes-m.availableBytes)/m.memoryBytes);
                }
                list.put(obj);
            }
            data.put("hosts", list).put("hostsAt", t);
        }
        prefs.edit().putString("data", data.toString()).commit();
    }

    void clear() {
        prefs.edit().remove("data").remove("signed").commit();
    }

    boolean stale(long t) {
        return t != 0 && System.currentTimeMillis()-t > (minutes+1)*60000L;
    }
    boolean low() {
        return usageAt > 0 && limit > 0 && data.optDouble("balance") <= limit;
    }
    String flag() {
        if (!signed) return "未登录";
        if (data.has("usageError")) return "用量失败";
        if (data.has("hostsError")) return "主机失败";
        if (stale(usageAt) || stale(hostsAt)) return "已过期";
        return low() ? "余额低" : "";
    }
    String stamp(long at) {
        if (at==0) return "—";
        return new SimpleDateFormat(System.currentTimeMillis()-at>86400000L?"MM/dd HH:mm":"HH:mm", Locale.CHINA).format(new Date(at));
    }
    String count() {
        if (hostsAt==0) return "主机未知";
        return (data.has("hostsError") || stale(hostsAt) ? "上次 " : "") + hosts.length()+" 台主机";
    }
    String name(JSONObject h) {
        return hidden || !h.has("name") ? "主机 "+h.optString("id").substring(0,4) : h.optString("name");
    }
    static String drive(JSONObject h) {
        switch (h.optString("drive")) {
            case "MOUNTED": return "Drive 已挂载";
            case "UNMOUNTED": return "Drive 未挂载";
            case "UNAVAILABLE": return "Drive 不可用";
            default: return "Drive 未知";
        }
    }
    String kernel(JSONObject h) {
        if (!metrics) return "";
        switch (h.optString("kernel")) {
            case "IDLE": return "内核空闲";
            case "BUSY": return "内核忙碌";
            case "NONE": return "无内核";
            default: return h.has("name") ? "采样不可用" : "未命名";
        }
    }
    String number(String key) {
        return usageAt==0 ? "—" : String.format(Locale.US,"%.2f",data.optDouble(key));
    }
    String estimate() {
        double rate=data.optDouble("rate"), balance=data.optDouble("balance");
        if (!(rate>0 && balance>=0)) return "—";
        double hours=balance/rate;
        return hours>999 ? "999+" : String.format(Locale.US,hours<10?"%.1f":"%.0f",hours);
    }
}
