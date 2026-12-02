package io.github.spawnmap.area;

import static org.junit.jupiter.api.Assertions.*;

import com.mapsyncer.mca.ChunkSectionParser.BlockState;
import com.mapsyncer.mca.LightMode;
import com.mapsyncer.mca.convert.model.MapRegionData;
import com.mapsyncer.mca.convert.model.OverlayEntry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AreaMaskTest {

    private static MapRegionData fullRegion() {
        MapRegionData d = new MapRegionData(-64, LightMode.SURFACE);
        BlockState stone = new BlockState("minecraft:stone", java.util.Map.of());
        for (int x = 0; x < 512; x++) {
            for (int z = 0; z < 512; z++) {
                d.hasData[x][z] = true;
                d.biomeNames[x][z] = "minecraft:plains";
                d.heightMap[x][z] = 70;
                d.topBlockY[x][z] = 70;
                d.blockStates[x][z] = stone;
                List<OverlayEntry> l = new ArrayList<>();
                l.add(new OverlayEntry(stone, 71, 5, 0));
                d.overlays.put(x * 512 + z, l);
            }
        }
        for (int cx = 0; cx < 32; cx++) {
            for (int cz = 0; cz < 32; cz++) {
                d.chunkExists[cx][cz] = true;
            }
        }
        return d;
    }

    @Test
    void masksRegionMinus2() {
        MapRegionData d = fullRegion();
        AreaMask.apply(d, -2, 0, new Area(-1000, 1000, -1000, 1000));

        // chunk 0 covers blocks -1024..-1009: fully outside
        assertFalse(d.chunkExists[0][0]);
        // chunk 1 covers -1008..-993: partially inside, still exists
        assertTrue(d.chunkExists[1][0]);
        // local x = block x + 1024; block -1000 -> local 24
        for (int z = 0; z < 512; z++) {
            for (int x = 0; x < 24; x++) {
                assertFalse(d.hasData[x][z], "x=" + x);
                assertNull(d.biomeNames[x][z]);
                assertNull(d.blockStates[x][z]);
                assertEquals(-64, d.heightMap[x][z]);
                assertEquals(-1, d.topBlockY[x][z]);
                assertNull(d.overlays.get(x * 512 + z));
            }
        }
        assertTrue(d.hasData[24][0]);
        assertNotNull(d.biomeNames[24][0]);
        assertNotNull(d.overlays.get(24 * 512));
        // chunk 0 pixels are masked as well
        assertFalse(d.hasData[0][0]);
        // z beyond 1000 is not in region (-2,0) range 0..511 -> all inside
        assertTrue(d.hasData[100][511]);
    }

    @Test
    void masksZEdge() {
        MapRegionData d = fullRegion();
        AreaMask.apply(d, 0, 1, new Area(-1000, 1000, -1000, 1000));
        // region z=1 spans 512..1023; block 1000 -> local 488
        assertTrue(d.hasData[0][488]);
        assertFalse(d.hasData[0][489]);
        assertNull(d.overlays.get(489));
        assertTrue(d.chunkExists[0][29]); // 976..991 inside
        assertTrue(d.chunkExists[0][30]); // 992..1007 partial
        assertFalse(d.chunkExists[0][31]); // 1008..1023 outside
    }
}
