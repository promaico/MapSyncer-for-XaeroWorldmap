package io.github.spawnmap.area;

import java.util.ArrayList;
import java.util.List;

/** Inclusive block-coordinate rectangle. */
public record Area(int minX, int maxX, int minZ, int maxZ) {

    public static final int LIMIT = 30_000_000;

    public Area {
        if (minX > maxX || minZ > maxZ) {
            throw new IllegalArgumentException("min must not exceed max: " + minX + ".." + maxX + ", " + minZ + ".." + maxZ);
        }
        if (Math.abs((long) minX) > LIMIT || Math.abs((long) maxX) > LIMIT
            || Math.abs((long) minZ) > LIMIT || Math.abs((long) maxZ) > LIMIT) {
            throw new IllegalArgumentException("coordinates must be within +-" + LIMIT);
        }
    }

    public boolean containsBlock(int x, int z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    /** Number of regions touched by this area; computed in long, never materializes them. */
    public long regionCount() {
        return (Math.floorDiv(maxX, 512) - Math.floorDiv(minX, 512) + 1L)
            * (Math.floorDiv(maxZ, 512) - Math.floorDiv(minZ, 512) + 1L);
    }

    /** Regions touched by this area, sorted by (rx, rz). */
    public List<RegionPos> regions() {
        int rx0 = Math.floorDiv(minX, 512);
        int rx1 = Math.floorDiv(maxX, 512);
        int rz0 = Math.floorDiv(minZ, 512);
        int rz1 = Math.floorDiv(maxZ, 512);
        List<RegionPos> out = new ArrayList<>((int) Math.min(regionCount(), 1 << 16));
        for (int rx = rx0; rx <= rx1; rx++) {
            for (int rz = rz0; rz <= rz1; rz++) {
                out.add(new RegionPos(rx, rz));
            }
        }
        return out;
    }

    public boolean intersectsRegion(int rx, int rz) {
        return rx >= Math.floorDiv(minX, 512) && rx <= Math.floorDiv(maxX, 512)
            && rz >= Math.floorDiv(minZ, 512) && rz <= Math.floorDiv(maxZ, 512);
    }
}
