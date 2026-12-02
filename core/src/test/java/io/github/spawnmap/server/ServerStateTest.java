package io.github.spawnmap.server;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerStateTest {
    @TempDir Path dir;
    private static final Set<String> DEFAULT = Set.of("minecraft:overworld");

    @Test
    void missingFileUsesDefaults() {
        assertEquals(DEFAULT, ServerState.load(dir.resolve("state.json"), DEFAULT).enabledDimensions());
    }

    @Test
    void roundTrip() throws Exception {
        Path f = dir.resolve("w/spawnmap/state.json");
        ServerState s = new ServerState(Set.of("minecraft:the_nether", "minecraft:the_end"));
        s.save(f);
        assertEquals(s, ServerState.load(f, DEFAULT));
    }

    @Test
    void emptySetRoundTrips() throws Exception {
        Path f = dir.resolve("state.json");
        new ServerState(Set.of()).save(f);
        assertEquals(Set.of(), ServerState.load(f, DEFAULT).enabledDimensions());
    }

    @Test
    void corruptFileFallsBackAndIsRenamed() throws Exception {
        Path f = dir.resolve("state.json");
        Files.writeString(f, "{ this is not json");
        ServerState s = ServerState.load(f, DEFAULT);
        assertEquals(DEFAULT, s.enabledDimensions());
        assertFalse(Files.exists(f));
        try (Stream<Path> files = Files.list(dir)) {
            List<String> names = files.map(p -> p.getFileName().toString()).toList();
            assertEquals(1, names.size());
            assertTrue(names.get(0).startsWith("state.json.broken-"), names.toString());
        }
    }

    @Test
    void wrongStructureIsAlsoQuarantined() throws Exception {
        Path f = dir.resolve("state.json");
        Files.writeString(f, "{\"enabledDimensions\": 5}");
        assertEquals(DEFAULT, ServerState.load(f, DEFAULT).enabledDimensions());
        assertFalse(Files.exists(f));
    }
}
