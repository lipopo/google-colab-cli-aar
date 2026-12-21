package dev.colab.mobile;

import java.io.*;
import java.util.List;
import org.json.JSONObject;

public final class Templates {
    private final LocalStore store;
    Templates(LocalStore store) { this.store = store; }
    public void save(String name, Environment value) throws IOException {
        store.save("templates",name,value.data());
    }
    public Environment load(String name) throws Exception {
        JSONObject data = store.load("templates",name);
        if (data==null) throw new FileNotFoundException(name);
        return new Environment(data);
    }
    public List<String> list() { return store.names("templates"); }
    public void delete(String name) throws IOException { store.delete("templates",name); }
}
