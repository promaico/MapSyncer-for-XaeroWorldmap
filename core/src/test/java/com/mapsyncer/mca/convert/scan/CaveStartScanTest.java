package com.mapsyncer.mca.convert.scan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mapsyncer.mca.BlockPropertyLookup;
import com.mapsyncer.mca.ChunkDataParser;
import com.mapsyncer.mca.ChunkSectionParser;
import com.mapsyncer.mca.ChunkSectionParser.BlockState;
import com.mapsyncer.mca.ChunkSectionParser.SectionData;
import com.mapsyncer.mca.LightMode;
import com.mapsyncer.mca.RegionConverterStandalone.CaveModeParams;
import com.mapsyncer.mca.convert.model.MapRegionData;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Xaero starts a cave scan at any Y (the ceiling above the player, at most feet + 4), not only at the top of a
 * 16-block section. The column here: netherrack 0..65 (floor), air 66..72, netherrack ceiling 73..127.
 */
class CaveStartScanTest {
    private static final BlockState AIR = new BlockState("minecraft:air", Map.of());
    private static final BlockState ROCK = new BlockState("minecraft:netherrack", Map.of());

    private static final BlockPropertyLookup LOOKUP = new BlockPropertyLookup() {
        @Override public int getFlags(String n) { return n.equals("minecraft:air") ? FLAG_INVISIBLE : 0; }
        @Override public boolean isWater(String n) { return false; }
        @Override public boolean isTransparent(String n) { return false; }
        @Override public boolean isInvisible(String n) { return n.equals("minecraft:air"); }
        @Override public boolean shouldOverlay(String n) { return false; }
        @Override public boolean hasVanillaColor(String n) { return false; }
        @Override public boolean isGrassBlock(String n) { return false; }
        @Override public boolean isGlowing(String n) { return false; }
        @Override public boolean isTranslucentFluid(String n) { return false; }
        @Override public boolean isWaterloggedSurface(String n, Map<String, String> p) { return false; }
        @Override public boolean isWaterInheriting(String n) { return false; }
        @Override public int getLightBlock(String n) { return 0; }
    };

    private static SectionData single(int sectionY, BlockState state) {
        return new SectionData(sectionY, List.of(state), List.of(state.name()), null, 0,
                List.of("minecraft:nether_wastes"), null, 0, new byte[4096], new byte[4096], 0, 0);
    }

    /** Section with air at the given world Y range (inclusive) and netherrack elsewhere, 4 bits per entry. */
    private static SectionData mixed(int sectionY, int airFrom, int airTo) {
        long[] data = new long[256];
        for (int ly = 0; ly < 16; ly++) {
            int y = sectionY * 16 + ly;
            long palette = (y >= airFrom && y <= airTo) ? 0 : 1;
            for (int i = 0; i < 256; i++) {
                int index = (ly << 8) | i;
                data[index / 16] |= palette << ((index % 16) * 4);
            }
        }
        return new SectionData(sectionY, List.of(AIR, ROCK), List.of(AIR.name(), ROCK.name()), data, 4,
                List.of("minecraft:nether_wastes"), null, 0, new byte[4096], new byte[4096], 16, 0xFL);
    }

    private static ChunkDataParser.ChunkInfo chunk() {
        List<SectionData> sections = new ArrayList<>();
        for (int s = 7; s >= 0; s--) {
            sections.add(s == 4 ? mixed(4, 66, 72) : single(s, ROCK));
        }
        int[][] height = new int[16][16];
        for (int[] row : height) {
            java.util.Arrays.fill(row, 128);
        }
        SectionData[] lookup = new SectionData[8];
        for (SectionData s : sections) {
            lookup[s.sectionY()] = s;
        }
        return new ChunkDataParser.ChunkInfo(0, 0, 0, 0, "minecraft:full", height, sections, 0, lookup, null);
    }

    @ParameterizedTest
    @ValueSource(ints = {68, 72, 75, 79})
    void findsTheCaveFloorWhereverTheScanStartsInTheSection(int caveStart) {
        CaveModeParams params = new CaveModeParams(caveStart, 30);
        MapRegionData data = new MapRegionData(0, LightMode.CAVE, params);
        ChunkColumnScanner.scan(data, chunk(), 0, 128, LightMode.CAVE, params, false, LOOKUP);
        assertTrue(data.hasData[3][5], "pixel found for caveStart " + caveStart);
        assertEquals(65, data.heightMap[3][5], "floor height for caveStart " + caveStart);
    }
}
