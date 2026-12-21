package dev.colab.monitor;

import android.app.job.*;
import android.content.*;
import android.os.*;
import dev.colab.mobile.*;
import java.util.concurrent.*;

public final class SyncJob extends JobService {
    static final ExecutorService SERIAL=Executors.newSingleThreadExecutor();
    private static final int PERIODIC=300, MANUAL=301;
    private final ConcurrentMap<JobParameters,Future<?>> active=new ConcurrentHashMap<>();

    static void schedule(Context c) {
        Reading r=new Reading(c);
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        if(!r.signed || !Widgets.installed(c)) {
            jobs.cancel(PERIODIC);
            return;
        }
        long interval=r.minutes*60000L;
        JobInfo previous=jobs.getPendingJob(PERIODIC);
        if(previous==null || previous.getIntervalMillis()!=interval)
            jobs.schedule(new JobInfo.Builder(PERIODIC,new ComponentName(c,SyncJob.class))
                    .setPersisted(true).setPeriodic(interval).build());
    }
    static void request(Context c) {
        c.getSystemService(JobScheduler.class).schedule(
            new JobInfo.Builder(MANUAL,new ComponentName(c,SyncJob.class)).setOverrideDeadline(0).build());
    }
    static void sample(Context c) {
        Reading r=new Reading(c);
        if(!r.signed)return;
        try {
            r.save(new Colab(c).snapshot(r.metrics));
        } catch(Exception failure) {
            // A failed refresh must never replace a good balance with zero.
            try {
                Reading last=new Reading(c);
                last.data.put("usageError","UNAVAILABLE").put("hostsError","UNAVAILABLE");
                last.prefs.edit().putString("data",last.data.toString()).commit();
            } catch(org.json.JSONException ignored) {}
        }
        Widgets.publish(c);
    }
    @Override public boolean onStartJob(JobParameters params) {
        Handler main=new Handler(Looper.getMainLooper());
        active.put(params,SERIAL.submit(()->{
            try { sample(this); }
            finally {
                main.post(()->{
                    if(active.remove(params)!=null)jobFinished(params,false);
                    if(!new Reading(this).signed)schedule(this);
                });
            }
        }));
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) {
        Future<?> task=active.remove(params);
        if(task!=null)task.cancel(true);
        return false;
    }
}
