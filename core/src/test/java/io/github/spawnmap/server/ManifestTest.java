package io.github.spawnmap.server;

import static org.junit.jupiter.api.Assertions.*;

import io.github.spawnmap.area.Area;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManifestTest {
    @TempDir Path dir;
    private static final String SHA = "ab".repeat(32);

    private static Manifest sample() {
        Area a = new Area(-1000, 1000, -1000, 1000);
        RegionEntry ow = new RegionEntry(new RegionKey("minecraft:overworld", Integer.MAX_VALUE, -1, 0), SHA, 100);
        RegionEntry n1 = new RegionEntry(new RegionKey("minecraft:the_nether", Integer.MAX_VALUE, 0, 0), SHA, 50);
        RegionEntry n2 = new RegionEntry(new RegionKey("minecraft:the_nether", 3, 0, 0), SHA, 60);
        return new Manifest(Map.of(
            "minecraft:overworld", new Manifest.DimensionManifest(1L, a, List.of(ow)),
            "minecraft:the_nether", new Manifest.DimensionManifest(2L, a, List.of(n1, n2))));
    }

    @Test
    void roundTrip() throws Exception {
        Path f = dir.resolve("spawnmap/manifest.json");
        Manifest m = sample();
        m.save(f);
        assertEquals(m, Manifest.load(f));
    }

    @Test
    void entriesForExcludesDisabledDimensions() {
        List<RegionEntry> e = sample().entriesFor(Set.of("minecraft:overworld"));
        assertEquals(1, e.size());
        assertTrue(e.stream().allMatch(x -> x.key().dimension().equals("minecraft:overworld")));
        assertEquals(2, sample().entriesFor(Set.of("minecraft:the_nether")).size());
        assertTrue(sample().entriesFor(Set.of()).isEmpty());
    }

    @Test
    void missingFileIsEmpty() {
        assertTrue(Manifest.load(dir.resolve("manifest.json")).dimensions().isEmpty());
    }

    @Test
    void corruptFileIsEmptyAndQuarantined() throws Exception {
        Path f = dir.resolve("manifest.json");
        Files.writeString(f, "garbage");
        assertTrue(Manifest.load(f).dimensions().isEmpty());
        assertFalse(Files.exists(f));
        try (var s = Files.list(dir)) {
            assertTrue(s.anyMatch(p -> p.getFileName().toString().startsWith("manifest.json.broken-")));
        }
    }

    @Test
    void invalidEntryContentIsQuarantined() throws Exception {
        Path f = dir.resolve("manifest.json");
        Files.writeString(f, "{\"dimensions\":{\"minecraft:overworld\":{\"generatedAtEpochMs\":1,"
            + "\"area\":{\"minX\":0,\"maxX\":1,\"minZ\":0,\"maxZ\":1},\"regions\":"
            + "[{\"layer\":1,\"rx\":0,\"rz\":0,\"sha256\":\"zz\",\"size\":1}]}}}");
        assertTrue(Manifest.load(f).dimensions().isEmpty());
        assertFalse(Files.exists(f));
    }
}
