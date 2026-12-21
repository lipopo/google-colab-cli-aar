package dev.colab.mobile;

import java.util.*;
import org.json.*;

/** Linux VM counters. Null values mean that the platform did not report the metric. */
public final class RuntimeMetrics {
    public static final class Gpu {
        public final String name;
        public final Double percent, temperatureC, watts;
        public final Long usedBytes, totalBytes;
        private Gpu(JSONObject g) throws JSONException {
            name = g.getString("name");
            percent = number(g,"percent");
            temperatureC = number(g,"temperature");
            watts = number(g,"watts");
            usedBytes = g.isNull("used") ? null : g.getLong("used");
            totalBytes = g.isNull("total") ? null : g.getLong("total");
        }
    }
    public final String cpu, kernel;
    public final int cores;
    public final Double cpuPercent;
    public final long memoryBytes, diskBytes, freeBytes, rxBytesPerSecond, txBytesPerSecond, uptimeSeconds;
    public final Long availableBytes;
    public final List<Gpu> gpus;
    public final boolean gpuQueryAvailable;
    private static Double number(JSONObject o, String key) throws JSONException {
        return o.isNull(key) ? null : o.getDouble(key);
    }
    RuntimeMetrics(JSONObject m) throws JSONException {
        cpu = m.isNull("cpu") ? null : m.getString("cpu");
        kernel = m.optString("kernel","UNKNOWN");
        cores = m.getInt("cores");
        cpuPercent = number(m,"percent");
        memoryBytes = m.getLong("ram");
        availableBytes = m.isNull("available") ? null : m.getLong("available");
        diskBytes = m.getLong("disk");
        freeBytes = m.getLong("free");
        rxBytesPerSecond = m.getLong("rx");
        txBytesPerSecond = m.getLong("tx");
        uptimeSeconds = m.getLong("uptime");
        JSONArray rows = m.optJSONArray("gpus");
        gpuQueryAvailable = rows != null;
        List<Gpu> values = new ArrayList<>();
        if (rows != null) for (int i=0; i<rows.length(); i++) values.add(new Gpu(rows.getJSONObject(i)));
        gpus = Collections.unmodifiableList(values);
    }
}
