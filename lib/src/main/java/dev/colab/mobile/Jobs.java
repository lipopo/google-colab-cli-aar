package dev.colab.mobile;

import java.util.*;
import org.json.*;

/** A named record survives loss of the client, for the lifetime of this runtime. */
public final class Jobs {
    private final Session session;
    Jobs(Session session) { this.session = session; }

    /** Allocate an ID before submit, so even a lost reply can be reconciled. */
    public Job allocate() { return open(UUID.randomUUID().toString().replace("-", "")); }
    public Job open(String id) { return new Job(session, id); }
    public Job submit(String remoteScript, String... args) throws Exception {
        Job job = allocate();
        job.submit(remoteScript, args);
        return job;
    }
    public List<Job.Info> list() throws Exception {
        JSONArray rows = session.call("jobList").getJSONArray("jobs");
        List<Job.Info> result = new ArrayList<>();
        for (int i=0; i<rows.length(); i++) result.add(new Job.Info(rows.getJSONObject(i)));
        return Collections.unmodifiableList(result);
    }
}
