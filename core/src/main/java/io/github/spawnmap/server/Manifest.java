package io.github.spawnmap.server;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.spawnmap.area.Area;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What has been generated per dimension. Persisted in manifest.json. */
public record Manifest(Map<String, DimensionManifest> dimensions) {

    public record DimensionManifest(long generatedAtEpochMs, Area area, List<RegionEntry> regions) {
        public DimensionManifest {
            regions = List.copyOf(regions);
        }
    }

    public Manifest {
        dimensions = Collections.unmodifiableMap(new LinkedHashMap<>(dimensions));
    }

    public static Manifest empty() {
        return new Manifest(Map.of());
    }

    /** Missing file: empty. Corrupt file: renamed to manifest.json.broken-epoch, empty returned. Never throws for bad content. */
    public static Manifest load(Path file) {
        if (!Files.exists(file)) {
            return empty();
        }
        try {
            JsonObject root = JsonFiles.parseObject(JsonFiles.read(file));
            Map<String, DimensionManifest> dims = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("dimensions").entrySet()) {
                JsonObject d = e.getValue().getAsJsonObject();
                JsonObject a = d.getAsJsonObject("area");
                Area area = new Area(a.get("minX").getAsInt(), a.get("maxX").getAsInt(),
                    a.get("minZ").getAsInt(), a.get("maxZ").getAsInt());
                List<RegionEntry> regions = new ArrayList<>();
                for (JsonElement el : d.getAsJsonArray("regions")) {
                    JsonObject r = el.getAsJsonObject();
                    regions.add(new RegionEntry(
                        new RegionKey(e.getKey(), r.get("layer").getAsInt(), r.get("rx").getAsInt(), r.get("rz").getAsInt()),
                        r.get("sha256").getAsString(), r.get("size").getAsInt()));
                }
                dims.put(e.getKey(), new DimensionManifest(d.get("generatedAtEpochMs").getAsLong(), area, regions));
            }
            return new Manifest(dims);
        } catch (IOException e) {
            return empty();
        } catch (RuntimeException e) {
            JsonFiles.quarantine(file);
            return empty();
        }
    }

    public void save(Path file) throws IOException {
        JsonObject root = new JsonObject();
        JsonObject dims = new JsonObject();
        for (Map.Entry<String, DimensionManifest> e : dimensions.entrySet()) {
            DimensionManifest m = e.getValue();
            JsonObject d = new JsonObject();
            d.addProperty("generatedAtEpochMs", m.generatedAtEpochMs());
            JsonObject a = new JsonObject();
            a.addProperty("minX", m.area().minX());
            a.addProperty("maxX", m.area().maxX());
            a.addProperty("minZ", m.area().minZ());
            a.addProperty("maxZ", m.area().maxZ());
            d.add("area", a);
            JsonArray regions = new JsonArray();
            for (RegionEntry re : m.regions()) {
                JsonObject r = new JsonObject();
                r.addProperty("layer", re.key().layer());
                r.addProperty("rx", re.key().rx());
                r.addProperty("rz", re.key().rz());
                r.addProperty("sha256", re.sha256Hex());
                r.addProperty("size", re.size());
                regions.add(r);
            }
            d.add("regions", regions);
            dims.add(e.getKey(), d);
        }
        root.add("dimensions", dims);
        AtomicFiles.write(file, (root + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** All entries of the enabled dimensions, in manifest order. */
    public List<RegionEntry> entriesFor(Set<String> enabled) {
        List<RegionEntry> out = new ArrayList<>();
        for (Map.Entry<String, DimensionManifest> e : dimensions.entrySet()) {
            if (enabled.contains(e.getKey())) {
                out.addAll(e.getValue().regions());
            }
        }
        return out;
    }
}
