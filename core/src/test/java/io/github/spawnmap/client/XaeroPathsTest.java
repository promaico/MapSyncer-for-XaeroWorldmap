package io.github.spawnmap.client;

import static org.junit.jupiter.api.Assertions.*;

import io.github.spawnmap.protocol.RegionKey;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class XaeroPathsTest {
    @TempDir Path mw;

    @Test
    void surfacePath() {
        assertEquals(mw.resolve("3_-4.zip"),
                XaeroPaths.regionFile(mw, new RegionKey("minecraft:overworld", Integer.MAX_VALUE, 3, -4)));
    }

    @Test
    void cavePath() {
        assertEquals(mw.resolve("caves").resolve("-2").resolve("0_7.zip"),
                XaeroPaths.regionFile(mw, new RegionKey("minecraft:the_nether", -2, 0, 7)));
        assertEquals(mw.resolve("caves").resolve("5").resolve("1_1.zip"),
                XaeroPaths.regionFile(mw, new RegionKey("minecraft:the_nether", 5, 1, 1)));
    }

    @Test
    void resultNeverEscapes() {
        for (int layer : new int[] {Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE - 1, Integer.MAX_VALUE}) {
            Path p = XaeroPaths.regionFile(mw,
                    new RegionKey("minecraft:overworld", layer, Integer.MIN_VALUE, Integer.MAX_VALUE));
            assertTrue(p.startsWith(mw));
        }
    }

    @Test
    void escapingResultIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> XaeroPaths.requireInside(mw, mw.resolve("..").resolve("x.zip")));
        assertThrows(IllegalArgumentException.class, () -> XaeroPaths.requireInside(mw, mw.resolveSibling("other")));
        assertThrows(IllegalArgumentException.class,
                () -> XaeroPaths.regionFile(null, new RegionKey("minecraft:overworld", 0, 0, 0)));
    }
}
