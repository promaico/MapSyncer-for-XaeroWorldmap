package io.github.spawnmap.server;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AtomicFilesTest {
    @TempDir Path dir;

    private long tmpCount() throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".tmp")).count();
        }
    }

    @Test
    void writesAndOverwritesWithoutTmpLeft() throws Exception {
        Path f = dir.resolve("a/b/file.json");
        AtomicFiles.write(f, new byte[] {1, 2, 3});
        AtomicFiles.write(f, new byte[] {4});
        assertArrayEquals(new byte[] {4}, Files.readAllBytes(f));
        assertEquals(0, tmpCount());
        try (Stream<Path> s = Files.list(f.getParent())) {
            assertEquals(1, s.count());
        }
    }

    @Test
    void failureLeavesNoTmpAndKeepsTarget() throws Exception {
        // Injected failure: target is an existing non-empty directory, so the move must fail
        // (read-only directories are not reliable on Windows).
        Path target = dir.resolve("target");
        Files.createDirectories(target);
        Files.writeString(target.resolve("child"), "x");
        assertThrows(IOException.class, () -> AtomicFiles.write(target, new byte[] {1}));
        assertEquals(0, tmpCount());
        assertTrue(Files.isDirectory(target));
        assertTrue(Files.exists(target.resolve("child")));
    }
}
