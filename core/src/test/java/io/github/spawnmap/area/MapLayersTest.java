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
    void overworldAndEndAreSurfaceOnly() {
        assertEquals(List.of(Integer.MAX_VALUE), layers("minecraft:overworld", DimensionTypeInfo.overworld()));
        assertEquals(List.of(Integer.MAX_VALUE), layers("minecraft:the_end", DimensionTypeInfo.theEnd()));
    }
}
