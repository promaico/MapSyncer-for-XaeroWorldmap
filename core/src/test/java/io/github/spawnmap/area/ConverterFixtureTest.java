package io.github.spawnmap.area;

import static org.junit.jupiter.api.Assertions.*;

import com.mapsyncer.config.LayerPlan;
import com.mapsyncer.config.RegionGenerationPlanner;
import com.mapsyncer.mca.BlockPropertyLookup;
import com.mapsyncer.mca.DimensionTypeInfo;
import com.mapsyncer.mca.RegionConverterStandalone;
import com.mapsyncer.mca.RegionConverterStandalone.LayerConvertedRegion;
import com.mapsyncer.mca.convert.scan.RegionScanPass;
import com.mapsyncer.util.HashUtils;
import io.github.spawnmap.area.AreaRegionConverter.LayerOutput;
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

    private static byte[] unzip(byte[] zip) throws Exception {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e = in.getNextEntry();
            assertEquals("region.xaero", e.getName());
            return in.readAllBytes();
        }
    }

    private void check(String dim, DimensionTypeInfo info, LayerPlan plan, int expectedPasses) throws Exception {
        Path mca = fixture(dim);
        List<RegionScanPass> passes = RegionGenerationPlanner.plan(plan, info);
        assertEquals(expectedPasses, passes.size());

        List<LayerConvertedRegion> upstream =
            RegionConverterStandalone.convertRegionMulti(mca, 0, 0, info, passes, LOOKUP);
        assertEquals(expectedPasses, upstream.size());
        for (LayerConvertedRegion r : upstream) {
            assertTrue(r.xaeroData().length > 0, "layer " + r.caveLayer());
        }

        // Equivalence: an area covering the whole region must not change a single byte.
        List<LayerOutput> full = AreaRegionConverter.convert(
            mca, 0, 0, info, passes, LOOKUP, new Area(0, 511, 0, 511));
        assertEquals(expectedPasses, full.size());
        for (int i = 0; i < full.size(); i++) {
            assertEquals(upstream.get(i).caveLayer(), full.get(i).caveLayer());
            assertArrayEquals(upstream.get(i).xaeroData(), unzip(full.get(i).zip()), "layer " + full.get(i).caveLayer());
        }

        List<LayerOutput> masked = AreaRegionConverter.convert(
            mca, 0, 0, info, passes, LOOKUP, new Area(0, 100, 0, 100));
        assertEquals(expectedPasses, masked.size());
        for (int i = 0; i < masked.size(); i++) {
            byte[] m = unzip(masked.get(i).zip());
            assertTrue(m.length > 0);
            assertTrue(m.length < upstream.get(i).xaeroData().length, "masked smaller, layer " + masked.get(i).caveLayer());
            assertTrue(HashUtils.isValidRegionZip(masked.get(i).zip()));
        }
    }
}
