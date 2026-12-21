package dev.colab.mobile;

import org.json.*;

/** Uses huggingface_hub on the VM. Pass null to download a public snapshot anonymously. */
public final class HuggingFace {
    public enum Type { MODEL, DATASET }
    private final Session session;
    HuggingFace(Session session) { this.session = session; }

    public String whoami(String token) throws Exception {
        return session.call("hfWho","token",token).getString("name");
    }
    public void download(Type type, String repo, String revision, String path, String token) throws Exception {
        JSONObject request = session.request("hfDownload","type",type == Type.MODEL ? "model" : "dataset",
                "repo",repo,"revision",revision,"path",path,"token",token);
        Sdk.call(session.cli,request,ColabMonitor.SILENT,null,3700);
    }
    public String uploadModel(String repo, String path, String token) throws Exception {
        JSONObject request = session.request("hfUpload","repo",repo,"path",path,"token",token);
        return Sdk.call(session.cli,request,ColabMonitor.SILENT,null,3700).getString("revision");
    }
}
