package io.github.spawnmap.area;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mapsyncer.config.RegionGenerationPlanner;
import com.mapsyncer.mca.DimensionTypeInfo;
import com.mapsyncer.mca.convert.scan.RegionScanPass;
import java.util.List;
import org.junit.jupiter.api.Test;

class MapLayersTest {
    private static List<Integer> layers(String dimension, DimensionTypeInfo info) {
        return RegionGenerationPlanner.plan(MapLayers.plan(dimension), info).stream()
                .map(RegionScanPass::caveLayer)
                .toList();
    }

    @Test
    void netherHasTheSurfaceAndEveryCaveLayerBelowTheRoof() {
        assertEquals(List.of(Integer.MAX_VALUE, 0, 1, 2, 3, 4, 5, 6, 7),
                layers("minecraft:the_nether", DimensionTypeInfo.nether()));
    }

    @Test
    void netherCaveLayersMatchXaerosLiveCaveMode() {
        List<RegionScanPass> caves = RegionGenerationPlanner.plan(MapLayers.plan("minecraft:the_nether"),
                DimensionTypeInfo.nether()).stream().filter(p -> p.caveLayer() != Integer.MAX_VALUE).toList();
        assertEquals(8, caves.size());
        for (RegionScanPass pass : caves) {
            // middle of the layer, filed by Xaero under start >> 4, with Xaero's default cave depth
            assertEquals(pass.caveLayer() * 16 + 8, pass.caveParams().caveStart());
            assertEquals(pass.caveLayer(), pass.caveParams().caveStart() >> 4);
            assertEquals(30, pass.caveParams().caveDepth());
        }
    }

    @Test
    void overworldAndEndAreSurfaceOnly() {
        assertEquals(List.of(Integer.MAX_VALUE), layers("minecraft:overworld", DimensionTypeInfo.overworld()));
        assertEquals(List.of(Integer.MAX_VALUE), layers("minecraft:the_end", DimensionTypeInfo.theEnd()));
    }
}
