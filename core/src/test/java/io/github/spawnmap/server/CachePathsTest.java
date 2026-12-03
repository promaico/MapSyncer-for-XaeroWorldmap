package io.github.spawnmap.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mapsyncer.util.DimensionPathMapping;
import io.github.spawnmap.protocol.RegionKey;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CachePathsTest {
    @TempDir
    Path world;

    @BeforeEach
    void setUp() {
        DimensionPathMapping.resetInstance();
        DimensionPathMapping.getInstance().initialize(26);
    }

    @Test
    void layoutMatchesSpec() {
        Path cache = CachePaths.cacheRoot(world);
        assertEquals(world.resolve("spawnmap").resolve("cache"), cache);
        assertEquals(cache.resolve("null").resolve("surface").resolve("0_-1.zip"),
            CachePaths.regionFile(cache, new RegionKey("minecraft:overworld", Integer.MAX_VALUE, 0, -1)));
        assertEquals(cache.resolve("DIM-1").resolve("-16").resolve("-2_3.zip"),
            CachePaths.regionFile(cache, new RegionKey("minecraft:the_nether", -16, -2, 3)));
        assertEquals(cache.resolve("DIM1").resolve("surface").resolve("1_1.zip"),
            CachePaths.regionFile(cache, new RegionKey("minecraft:the_end", Integer.MAX_VALUE, 1, 1)));
    }

    @Test
    void stagingIsSiblingOfCacheAndUsesSameLayout() {
        Path staging = CachePaths.stagingRoot(world);
        assertEquals(world.resolve("spawnmap").resolve("staging"), staging);
        Path job = staging.resolve("123");
        assertEquals(job.resolve("null").resolve("surface").resolve("0_-1.zip"),
            CachePaths.regionFile(job, new RegionKey("minecraft:overworld", Integer.MAX_VALUE, 0, -1)));
    }

    @Test
    void customDimensionStaysInsideCache() {
        Path cache = CachePaths.cacheRoot(world);
        Path p = CachePaths.regionFile(cache, new RegionKey("pack:one/two", Integer.MAX_VALUE, 0, 0));
        assertTrue(p.toAbsolutePath().normalize().startsWith(cache.toAbsolutePath().normalize()));
        assertEquals(cache.resolve("pack$one%two").resolve("surface").resolve("0_0.zip"), p);
    }
}
