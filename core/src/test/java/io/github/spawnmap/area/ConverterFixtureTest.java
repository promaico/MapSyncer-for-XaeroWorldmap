package io.github.spawnmap.area;

import static org.junit.jupiter.api.Assertions.*;

import com.mapsyncer.config.LayerPlan;
import com.mapsyncer.config.RegionGenerationPlanner;
import com.mapsyncer.mca.BlockPropertyLookup;
import com.mapsyncer.mca.DimensionTypeInfo;
import com.mapsyncer.mca.RegionConverterStandalone;
import com.mapsyncer.mca.RegionConverterStandalone.LayerConvertedRegion;
import com.mapsyncer.mca.convert.io.McaRegionLoader;
import com.mapsyncer.mca.convert.io.McaRegionLoader.PassMapData;
import com.mapsyncer.mca.convert.io.XaeroBinaryWriter;
import com.mapsyncer.mca.convert.scan.RegionScanPass;
import com.mapsyncer.util.HashUtils;
import java.io.ByteArrayInputStream;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

class ConverterFixtureTest {

    private static final BlockPropertyLookup LOOKUP = new BlockPropertyLookup() {
        private boolean air(String n) {
            return n.equals("minecraft:air") || n.equals("minecraft:cave_air") || n.equals("minecraft:void_air");
        }
        @Override public int getFlags(String n) { return air(n) ? FLAG_INVISIBLE : 0; }
        @Override public boolean isWater(String n) { return false; }
        @Override public boolean isTransparent(String n) { return false; }
        @Override public boolean isInvisible(String n) { return air(n); }
        @Override public boolean shouldOverlay(String n) { return false; }
        @Override public boolean hasVanillaColor(String n) { return false; }
        @Override public boolean isGrassBlock(String n) { return false; }
        @Override public boolean isGlowing(String n) { return false; }
        @Override public boolean isTranslucentFluid(String n) { return false; }
        @Override public boolean isWaterloggedSurface(String n, Map<String, String> p) { return false; }
        @Override public boolean isWaterInheriting(String n) { return false; }
        @Override public int getLightBlock(String n) { return 0; }
    };

    private static Path fixture(String dim) throws URISyntaxException {
        return Path.of(ConverterFixtureTest.class.getResource("/fixtures/" + dim + "/r.0.0.mca").toURI());
    }

    @Test
    void overworld() throws Exception {
        check("overworld", DimensionTypeInfo.overworld(), LayerPlan.surfaceOnly(), 1);
    }

    @Test
    void nether() throws Exception {
        check("the_nether", DimensionTypeInfo.nether(), LayerPlan.mixed(LayerPlan.DEFAULT_CAVE_START), 2);
    }

    private void check(String dim, DimensionTypeInfo info, LayerPlan plan, int expectedPasses) throws Exception {
        Path mca = fixture(dim);
        List<RegionScanPass> passes = RegionGenerationPlanner.plan(plan, info);
        assertEquals(expectedPasses, passes.size());

        List<LayerConvertedRegion> converted =
            RegionConverterStandalone.convertRegionMulti(mca, 0, 0, info, passes, LOOKUP);
        assertEquals(expectedPasses, converted.size());
        for (LayerConvertedRegion r : converted) {
            assertTrue(r.xaeroData().length > 0, "layer " + r.caveLayer());
        }

        List<PassMapData> loaded = McaRegionLoader.loadMulti(
            mca, info.minY(), info.maxY(), info.hasSkylight(), LOOKUP, passes);
        Area area = new Area(0, 100, 0, 100);
        for (PassMapData p : loaded) {
            byte[] full = XaeroBinaryWriter.serialize(p.data(), info.minY(), LOOKUP);
            AreaMask.apply(p.data(), 0, 0, area);
            byte[] masked = XaeroBinaryWriter.serialize(p.data(), info.minY(), LOOKUP);
            assertTrue(masked.length < full.length, "masked must be smaller, layer " + p.pass().caveLayer());
            assertTrue(masked.length > 0);

            byte[] zip = RegionZip.wrap(masked);
            assertTrue(HashUtils.isValidRegionZip(zip));
            try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
                ZipEntry e = in.getNextEntry();
                assertEquals("region.xaero", e.getName());
                assertArrayEquals(masked, in.readAllBytes());
            }
        }
    }
}
