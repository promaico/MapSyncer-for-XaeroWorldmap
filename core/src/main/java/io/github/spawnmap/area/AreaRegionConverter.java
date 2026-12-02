package io.github.spawnmap.area;

import com.mapsyncer.mca.BlockPropertyLookup;
import com.mapsyncer.mca.DimensionTypeInfo;
import com.mapsyncer.mca.convert.io.McaRegionLoader;
import com.mapsyncer.mca.convert.io.McaRegionLoader.PassMapData;
import com.mapsyncer.mca.convert.io.XaeroBinaryWriter;
import com.mapsyncer.mca.convert.scan.RegionScanPass;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Converts one MCA region into masked, zip-wrapped Xaero data, one output per non-empty pass. */
public final class AreaRegionConverter {

    /** Zip-wrapped Xaero region for one layer. */
    public record LayerOutput(int caveLayer, byte[] zip) {}

    private AreaRegionConverter() {}

    public static List<LayerOutput> convert(Path mca, int regionX, int regionZ, DimensionTypeInfo info,
                                            List<RegionScanPass> passes, BlockPropertyLookup lookup,
                                            Area area) throws IOException {
        if (!Files.exists(mca) || passes.isEmpty()) {
            return List.of();
        }
        List<PassMapData> loaded = McaRegionLoader.loadMulti(
            mca, info.minY(), info.maxY(), info.hasSkylight(), lookup, passes);
        List<LayerOutput> out = new ArrayList<>();
        for (PassMapData p : loaded) {
            AreaMask.apply(p.data(), regionX, regionZ, area);
            if (!p.data().hasAnyMapData()) {
                continue;
            }
            byte[] xaero = XaeroBinaryWriter.serialize(p.data(), info.minY(), lookup);
            out.add(new LayerOutput(p.pass().caveLayer(), RegionZip.wrap(xaero)));
        }
        return out;
    }
}
