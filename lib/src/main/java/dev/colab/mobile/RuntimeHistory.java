package dev.colab.mobile;

import java.util.*;
import org.json.*;

/** Local per-install metadata. No account credentials, scripts, log contents or environment values. */
public final class RuntimeHistory {
    public static final class Record {
        public final String id, name, label, tags, notes, template;
        public final long createdMillis, lastSeenMillis, endedMillis;
        public final Map<String,Job.State> jobs;
        Record(String id, JSONObject value) throws JSONException {
            this.id=id;
            name=value.optString("name","");
            label=value.optString("label","");
            tags=value.optString("tags","");
            notes=value.optString("notes","");
            template=value.optString("template","");
            createdMillis=value.optLong("created");
            lastSeenMillis=value.optLong("seen");
            endedMillis=value.optLong("ended");
            Map<String,Job.State> states = new HashMap<>();
            JSONObject tracked = value.optJSONObject("jobs");
            if (tracked!=null) for (Iterator<String> it=tracked.keys(); it.hasNext();) {
                String key=it.next();
                states.put(key, Job.State.valueOf(tracked.getString(key)));
            }
            jobs=Collections.unmodifiableMap(states);
        }
    }
    private final LocalStore store;
    RuntimeHistory(LocalStore store) { this.store=store; }

    private JSONObject read(String id) throws Exception {
        JSONObject data=store.load("history",id);
        return data==null ? new JSONObject() : data;
    }
    public Record get(String id) throws Exception { return new Record(id, read(id)); }
    public List<Record> list() throws Exception {
        List<Record> result=new ArrayList<>();
        for (String id:store.names("history")) result.add(get(id));
        result.sort((a,b)->Long.compare(b.lastSeenMillis,a.lastSeenMillis));
        return result;
    }
    public void forget(String id) throws Exception { store.delete("history",id); }
    public void annotate(String id, String label, String tags, String notes, String template) throws Exception {
        synchronized (LocalStore.class) {
            store.save("history",id,read(id).put("label",label).put("tags",tags)
                    .put("notes",notes).put("template",template));
        }
    }
    void seen(String id, String name, long timestamp, boolean created) throws Exception {
        synchronized (LocalStore.class) {
            JSONObject data=read(id);
            if (created) data.put("created",timestamp);
            if (name!=null) data.put("name",name);
            if (timestamp>=data.optLong("ended")) data.remove("ended");
            store.save("history",id,data.put("seen",Math.max(timestamp,data.optLong("seen"))));
        }
    }
    void ended(String id, long timestamp) throws Exception {
        synchronized (LocalStore.class) {
            JSONObject data=read(id);
            if (timestamp>=data.optLong("seen")) store.save("history",id,data.put("ended",timestamp));
        }
    }
    void job(String id, String job, Job.State state) throws Exception {
        synchronized (LocalStore.class) {
            JSONObject data=read(id);
            JSONObject jobs=data.optJSONObject("jobs");
            if (jobs==null) jobs=new JSONObject();
            String last=jobs.optString(job,"UNKNOWN");
            // Concurrent status reads may complete out of order. Never regress a terminal job.
            if (Job.terminal(Job.State.valueOf(last))) return;
            if (!state.name().equals(last) || !jobs.has(job)) {
                if (Job.terminal(state)) {
                    JSONObject pending=data.optJSONObject("pending");
                    if(pending==null) pending=new JSONObject();
                    data.put("pending",pending.put(job,state.name()));
                }
                store.save("history",id,data.put("jobs",jobs.put(job,state.name())));
            }
        }
    }
    Map<String,Job.State> takeEvents(String id) throws Exception {
        synchronized (LocalStore.class) {
            JSONObject data=read(id);
            JSONObject pending=data.optJSONObject("pending");
            if(pending==null) return Collections.emptyMap();
            Map<String,Job.State> result=new LinkedHashMap<>();
            for(Iterator<String> it=pending.keys();it.hasNext();) {
                String key=it.next();
                result.put(key,Job.State.valueOf(pending.getString(key)));
            }
            data.remove("pending");
            store.save("history",id,data);
            return result;
        }
    }
}
