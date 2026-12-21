package dev.colab.mobile;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static dev.colab.mobile.ColabMonitor.*;

/** Stateful policy for one signed-in account. Feed snapshots serially on a worker thread. */
public final class RuntimeManager {
    public enum Kind {
        LOW_BALANCE, SESSION_ENDED, DRIVE_LOST, IDLE, JOB_SUCCEEDED, JOB_FAILED,
        JOB_CANCELLED, JOB_LOST, RELEASED, RELEASE_SKIPPED, RELEASE_FAILED, QUERY_FAILED
    }
    public static final class Event {
        public final Kind kind;
        public final String sessionId, jobId;
        Event(Kind kind,String sessionId,String jobId) {
            this.kind=kind;
            this.sessionId=sessionId;
            this.jobId=jobId;
        }
    }

    interface Backend {
        List<Job.Info> jobs(ColabMonitor.Session session) throws Exception;
        void stop(ColabMonitor.Session session) throws Exception;
    }

    private final Backend backend;
    private final RuntimeHistory history;
    private final double lowBalance;
    private final long idleMillis;
    private final Map<String,Long> idle = new HashMap<>();
    private final Set<String> warned = new HashSet<>(), present = new HashSet<>(), missing = new HashSet<>(),
            mounted = new HashSet<>();
    private final Map<String,String> releases = new ConcurrentHashMap<>();
    private boolean low;

    public RuntimeManager(Colab cli, double lowBalanceCU, long idleSeconds) {
        this(cli.history(), lowBalanceCU, idleSeconds, new Backend() {
            public List<Job.Info> jobs(ColabMonitor.Session value) throws Exception {
                return new Session(cli,value).jobs().list();
            }
            public void stop(ColabMonitor.Session value) throws Exception { new Session(cli,value).stop(); }
        });
    }

    RuntimeManager(RuntimeHistory history, double balance, long idleSeconds, Backend backend) {
        if (!Double.isFinite(balance) || balance<0 || idleSeconds<0) throw new IllegalArgumentException();
        this.history=history;
        this.backend=backend;
        lowBalance=balance;
        idleMillis=Math.multiplyExact(idleSeconds,1000L);
    }

    /** In memory, one-shot. Only for a dedicated VM. No automatic retries of a stop request. */
    public void releaseAfter(String sessionId, String jobId) {
        if (!sessionId.matches("[0-9a-f]{16}") || !jobId.matches("[0-9a-f]{32}"))
            throw new IllegalArgumentException();
        releases.put(sessionId,jobId);
    }
    public void disarm(String sessionId) { releases.remove(sessionId); }

    private void resetIdle(String id) { idle.remove(id); warned.remove(id); }

    public synchronized List<Event> observe(Snapshot snapshot) {
        List<Event> events=new ArrayList<>();
        if (snapshot.usage!=null) {
            boolean next=snapshot.usage.balance<=lowBalance;
            if(next && !low) events.add(new Event(Kind.LOW_BALANCE,null,null));
            low=next;
        }
        if(snapshot.sessionsError!=null) {
            idle.clear();
            warned.clear();
            missing.clear();
            return events;
        }
        Set<String> absent=new HashSet<>(present);
        for(ColabMonitor.Session s:snapshot.sessions) {
            present.add(s.id);
            missing.remove(s.id);
            absent.remove(s.id);
            if(s.drive==DriveState.MOUNTED) mounted.add(s.id);
            if((s.drive==DriveState.UNMOUNTED || s.drive==DriveState.UNAVAILABLE) && mounted.remove(s.id))
                events.add(new Event(Kind.DRIVE_LOST,s.id,null));
            try {
                history.seen(s.id,s.name,snapshot.timestampMillis,false);
                inspect(s,snapshot.timestampMillis,events);
            } catch(Exception e) {
                resetIdle(s.id);
                events.add(new Event(Kind.QUERY_FAILED,s.id,null));
            }
        }
        for(String id:absent) {
            resetIdle(id);
            if(missing.add(id)) continue; // Require two consecutive successful lists.
            missing.remove(id);
            present.remove(id);
            mounted.remove(id);
            disarm(id);
            events.add(new Event(Kind.SESSION_ENDED,id,null));
            try {
                history.ended(id,snapshot.timestampMillis);
                for(Map.Entry<String,Job.State> job:history.get(id).jobs.entrySet()) {
                    if (unfinished(job.getValue())) history.job(id,job.getKey(),Job.State.LOST);
                }
                completed(id,events);
            } catch(Exception e) { events.add(new Event(Kind.QUERY_FAILED,id,null)); }
        }
        return events;
    }

    private void completed(String id,List<Event> events) throws Exception {
        for(Map.Entry<String,Job.State> job:history.takeEvents(id).entrySet())
            events.add(new Event(Kind.valueOf("JOB_"+job.getValue().name()),id,job.getKey()));
    }

    private static boolean unfinished(Job.State state) { return !Job.terminal(state); }

    private void inspect(ColabMonitor.Session s, long now, List<Event> events) throws Exception {
        Map<String,Job.State> tracked=history.get(s.id).jobs;
        String target=releases.get(s.id);
        boolean quiet=Boolean.FALSE.equals(s.localBusy) && s.metrics!=null &&
                ("IDLE".equals(s.metrics.kernel) || "NONE".equals(s.metrics.kernel));
        if(!quiet) resetIdle(s.id);
        if(target==null && !(quiet && idleMillis>0) &&
                tracked.values().stream().noneMatch(RuntimeManager::unfinished)) {
            completed(s.id,events);
            return;
        }
        boolean finished=false;
        Set<String> observed=new HashSet<>();
        for(Job.Info info:backend.jobs(s)) {
            observed.add(info.id);
            if(!info.finished()) quiet=false;
            if(info.id.equals(target)) finished=info.finished();
            if(!tracked.containsKey(info.id)) continue;
            history.job(s.id,info.id,info.state);
        }
        for(Map.Entry<String,Job.State> job:tracked.entrySet())
            if(unfinished(job.getValue()) && !observed.contains(job.getKey())) quiet=false;
        if(!quiet) resetIdle(s.id);
        else if(idleMillis>0) {
            if(!idle.containsKey(s.id)) idle.put(s.id,now);
            if(now-idle.get(s.id)>=idleMillis && warned.add(s.id))
                events.add(new Event(Kind.IDLE,s.id,null));
        }
        completed(s.id,events);
        if(finished && releases.remove(s.id,target)) {
            Kind result=Kind.RELEASE_SKIPPED;
            long age=System.currentTimeMillis()-now;
            if(quiet && tracked.containsKey(target) && age>=0 && age<90000 &&
                    s.drive==DriveState.UNMOUNTED && !Thread.currentThread().isInterrupted()) {
                try {
                    backend.stop(s);
                    result=Kind.RELEASED;
                } catch(Exception e) { result=Kind.RELEASE_FAILED; }
            }
            events.add(new Event(result,s.id,target));
        }
    }
}
