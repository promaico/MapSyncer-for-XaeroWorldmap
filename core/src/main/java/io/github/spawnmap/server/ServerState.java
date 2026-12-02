package io.github.spawnmap.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Runtime-enabled dimensions, persisted in state.json. */
public record ServerState(Set<String> enabledDimensions) {
    public ServerState {
        enabledDimensions = Collections.unmodifiableSet(new LinkedHashSet<>(enabledDimensions));
    }

    /**
     * Missing file: state is {@code enabledByDefault}. Corrupt file: renamed to state.json.broken-epoch and
     * {@code enabledByDefault} is used. Never throws for bad content.
     */
    public static ServerState load(Path file, Set<String> enabledByDefault) {
        if (!Files.exists(file)) {
            return new ServerState(enabledByDefault);
        }
        try {
            JsonObject o = JsonFiles.parseObject(JsonFiles.read(file));
            Set<String> out = new LinkedHashSet<>();
            for (JsonElement el : o.getAsJsonArray("enabledDimensions")) {
                out.add(el.getAsJsonPrimitive().getAsString());
            }
            return new ServerState(out);
        } catch (IOException e) {
            // unreadable, not necessarily corrupt: leave file alone
            return new ServerState(enabledByDefault);
        } catch (RuntimeException e) {
            JsonFiles.quarantine(file);
            return new ServerState(enabledByDefault);
        }
    }

    public void save(Path file) throws IOException {
        JsonObject o = new JsonObject();
        JsonArray a = new JsonArray();
        enabledDimensions.forEach(a::add);
        o.add("enabledDimensions", a);
        AtomicFiles.write(file, (o + "\n").getBytes(StandardCharsets.UTF_8));
    }
}
