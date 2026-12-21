package dev.colab.mobile;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.UTF_8;

/** SDK metadata lives outside the CLI workspace and Android backups. */
final class LocalStore {
    private final Path base;
    LocalStore(File home) { base = home.toPath().resolve("sdk"); }

    private Path file(String kind, String id) {
        if (!id.matches("[A-Za-z0-9_-]{1,64}")) throw new IllegalArgumentException("Invalid record name");
        return base.resolve(kind).resolve(id+".json");
    }
    JSONObject load(String kind, String id) throws Exception {
        Path file = file(kind,id);
        return Files.exists(file) ? new JSONObject(new String(Files.readAllBytes(file),UTF_8)) : null;
    }
    void save(String kind, String id, JSONObject data) throws IOException {
        Path file = file(kind,id);
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(),"data",".tmp");
        try {
            Files.write(tmp,data.toString().getBytes(UTF_8));
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
    List<String> names(String kind) {
        List<String> result = new ArrayList<>();
        String[] names = base.resolve(kind).toFile().list();
        if (names!=null) for(String name:names)
            if(name.endsWith(".json")) result.add(name.substring(0,name.length()-5));
        Collections.sort(result);
        return result;
    }
    void delete(String kind,String id) throws IOException { Files.deleteIfExists(file(kind,id)); }
}
