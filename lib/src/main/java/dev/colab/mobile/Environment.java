package dev.colab.mobile;

import java.util.*;
import org.json.*;

/** Non-secret configuration. Drive consent, Git credentials and variable values are supplied at apply time. */
public final class Environment {
    public enum Step { DRIVE, GITHUB, DIRECTORY, SYSTEM, PYTHON, INIT, CHECK }
    public interface Listener { void starting(Step step); }
    public static final class Report {
        public final String python;
        public final boolean nvcc, nvidiaSmi;
        public final Map<String,String> packages;
        Report(JSONObject data) throws JSONException {
            python = data.getString("python");
            nvcc = data.getBoolean("nvcc");
            nvidiaSmi = data.getBoolean("nvidiaSmi");
            JSONObject versions = data.getJSONObject("versions");
            Map<String,String> found = new HashMap<>();
            for (Iterator<String> it=versions.keys();it.hasNext();) {
                String name=it.next();
                found.put(name,versions.getString(name));
            }
            packages = Collections.unmodifiableMap(found);
        }
    }

    public static final class Builder {
        private String drive, repo, clonePath, requirements, script, cwd=".";
        private String[] system={}, python={};
        public Builder mountDrive(String path) { drive=path; return this; }
        public Builder gitHub(String repo, String path) {
            if (!repo.matches("[A-Za-z0-9_-]+/[A-Za-z0-9_-][A-Za-z0-9_.-]*"))
                throw new IllegalArgumentException("Expected owner/repo");
            this.repo=repo;
            clonePath=Objects.requireNonNull(path);
            return this;
        }
        public Builder workingDirectory(String path) { cwd=Objects.requireNonNull(path); return this; }
        public Builder systemPackages(String... values) { system=values.clone(); return this; }
        public Builder pythonPackages(String... values) { python=values.clone(); return this; }
        public Builder requirements(String path) { requirements=path; return this; }
        public Builder initialize(String pythonFile) { script=pythonFile; return this; }
        public Environment build() throws JSONException {
            JSONObject data = new JSONObject().put("cwd",cwd).put("drive",drive).put("repo",repo)
                    .put("clonePath",clonePath).put("requirements",requirements).put("script",script)
                    .put("system",new JSONArray(Arrays.asList(system))).put("python",new JSONArray(Arrays.asList(python)));
            return new Environment(data);
        }
    }
    public static Builder builder() { return new Builder(); }
    private final JSONObject config;
    Environment(JSONObject data) { config=data; }
    JSONObject data() { return config; }

    public Report prepare(Session s, Colab.Interaction ui, String gitToken, Map<String,String> variables,
                          Listener progress) throws Exception {
        for (Step step:Step.values()) {
            if (step==Step.DRIVE) {
                if (config.has("drive")) {
                    Objects.requireNonNull(ui, "Drive requires user interaction");
                    progress.starting(step);
                    Sdk.call(s.cli,s.request("mount","path",config.getString("drive")),ui,null,1200);
                }
                continue;
            }
            if (step==Step.GITHUB) {
                if (config.has("repo")) {
                    progress.starting(step);
                    GitHub git = s.github(config.getString("repo"),config.getString("clonePath"));
                    try { git.cloneRepo(gitToken); }
                    catch (Session.Failure conflict) {
                        if (!"EXISTS".equals(conflict.code)) throw conflict;
                        git.pull(gitToken);
                    }
                }
                continue;
            }
            JSONArray packages = config.getJSONArray(step==Step.SYSTEM?"system":"python");
            if ((step==Step.SYSTEM && packages.length()==0)
                    || (step==Step.PYTHON && packages.length()==0 && !config.has("requirements"))
                    || (step==Step.INIT && !config.has("script"))) continue;
            progress.starting(step);
            JSONObject request = s.request("prepare","step",step.name(),"cwd",config.getString("cwd"),
                    "packages",packages,"requirements",config.opt("requirements"),"script",config.opt("script"),
                    "env",step==Step.INIT ? new JSONObject(variables) : null);
            JSONObject result = Sdk.call(s.cli,request,ColabMonitor.SILENT,null,3700);
            if (step==Step.CHECK) return new Report(result);
        }
        throw new AssertionError();
    }
    public Job submit(Session s, Map<String,String> variables, String remoteScript, String... args) throws Exception {
        Job job = s.jobs().allocate();
        job.submitIn(config.getString("cwd"),variables,remoteScript,args);
        return job;
    }
}
