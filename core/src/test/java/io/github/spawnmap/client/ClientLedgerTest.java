package io.github.spawnmap.client;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientLedgerTest {
    @TempDir Path dir;
    static final String SHA = "a".repeat(64);

    @Test
    void roundTripAndNormalizesBackslashes() throws Exception {
        Path f = dir.resolve("x/spawnmap-ledger.json");
        ClientLedger l = ClientLedger.load(f);
        l.record("mw\\caves\\1\\0_0.zip", SHA);
        l.save();
        ClientLedger r = ClientLedger.load(f);
        assertEquals(Optional.of(SHA), r.writtenSha("mw/caves/1/0_0.zip"));
        assertEquals(Optional.empty(), r.writtenSha("other"));
    }

    @Test
    void corruptFileIsRenamedAndReplacedByEmpty() throws Exception {
        Path f = dir.resolve("spawnmap-ledger.json");
        Files.writeString(f, "{ nope");
        assertEquals(Optional.empty(), ClientLedger.load(f).writtenSha("a"));
        try (Stream<Path> s = Files.list(dir)) {
            assertTrue(s.anyMatch(p -> p.getFileName().toString().contains(".broken-")));
        }
    }

    @Test
    void rejectsBadShaAndTraversalKeys() {
        ClientLedger l = ClientLedger.load(dir.resolve("l.json"));
        assertThrows(IllegalArgumentException.class, () -> l.record("a", "xyz"));
        assertThrows(IllegalArgumentException.class, () -> l.record("../a", SHA));
        assertThrows(IllegalArgumentException.class, () -> l.record("/a", SHA));
    }

    @Test
    void relativePathIsSlashSeparatedAndInside() {
        ClientLedger l = ClientLedger.load(dir.resolve("l.json"));
        assertEquals("a/b.zip", l.relativePath(dir.resolve("a").resolve("b.zip")));
        assertThrows(IllegalArgumentException.class, () -> l.relativePath(dir.resolveSibling("zzz")));
    }
}
