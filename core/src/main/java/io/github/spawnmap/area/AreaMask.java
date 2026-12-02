package io.github.spawnmap.area;

import com.mapsyncer.mca.convert.model.MapRegionData;

/** Removes everything outside an {@link Area} from converted region data, before serialization. */
public final class AreaMask {

    private static final int REGION = 512;
    private static final int CHUNK = 16;
    private static final int CHUNKS = 32;

    private AreaMask() {}

    public static void apply(MapRegionData data, int regionX, int regionZ, Area area) {
        int baseX = regionX * REGION;
        int baseZ = regionZ * REGION;
        // Local pixel range inside the area, per axis (empty if lo > hi).
        int loX = Math.max(0, area.minX() - baseX);
        int hiX = Math.min(REGION - 1, area.maxX() - baseX);
        int loZ = Math.max(0, area.minZ() - baseZ);
        int hiZ = Math.min(REGION - 1, area.maxZ() - baseZ);

        for (int cx = 0; cx < CHUNKS; cx++) {
            for (int cz = 0; cz < CHUNKS; cz++) {
                int x0 = cx * CHUNK;
                int z0 = cz * CHUNK;
                boolean outside = x0 + CHUNK - 1 < loX || x0 > hiX || z0 + CHUNK - 1 < loZ || z0 > hiZ;
                if (outside) {
                    data.chunkExists[cx][cz] = false;
                }
                boolean inside = x0 >= loX && x0 + CHUNK - 1 <= hiX && z0 >= loZ && z0 + CHUNK - 1 <= hiZ;
                if (inside) {
                    continue;
                }
                for (int x = x0; x < x0 + CHUNK; x++) {
                    for (int z = z0; z < z0 + CHUNK; z++) {
                        if (x < loX || x > hiX || z < loZ || z > hiZ) {
                            clearPixel(data, x, z);
                        }
                    }
                }
            }
        }
    }

    private static void clearPixel(MapRegionData data, int x, int z) {
        data.hasData[x][z] = false;
        data.biomeNames[x][z] = null;
        data.heightMap[x][z] = data.minBuildHeight;
        data.topBlockY[x][z] = -1;
        data.blockStates[x][z] = null;
        data.overlays.remove(x * REGION + z);
    }
}
