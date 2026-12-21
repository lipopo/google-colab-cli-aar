package dev.colab.mobile;

import org.json.JSONArray;
import java.util.*;

/** Blocking API. Sign in explicitly with whoami before using it. */
public final class SessionManager {
    public enum Accelerator { CPU, T4, L4, G4, H100, A100, V5E1, V6E1 }
    private final Colab cli;
    SessionManager(Colab cli) { this.cli = cli; }
    public List<Session> list() throws Exception {
        JSONArray rows = Sdk.call(cli, Sdk.args("list")).getJSONArray("sessions");
        List<Session> result = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) result.add(new Session(cli, rows.getJSONObject(i)));
        return Collections.unmodifiableList(result);
    }
    public Session restore(String id) throws Exception {
        for (Session s : list()) if (s.id.equals(id)) return s;
        throw new Session.Failure("LOST");
    }
    public Session create(String name, Accelerator type, boolean highMemory) throws Exception {
        boolean tpu = type == Accelerator.V5E1 || type == Accelerator.V6E1;
        Session result = new Session(cli, Sdk.call(cli, Sdk.args("create", "name", name,
                "gpu", tpu || type == Accelerator.CPU ? null : type.name(),
                "tpu", tpu ? type.name() : null, "highMem", highMemory)));
        // A failed local history write must not mask a successful VM allocation.
        try { cli.history().seen(result.id,result.name,System.currentTimeMillis(),true); }
        catch (Exception ignored) {}
        return result;
    }
}
