package io.github.spawnmap.protocol;

/** layer: Integer.MAX_VALUE is the surface; other ints are cave layers. */
public record RegionKey(String dimension, int layer, int rx, int rz) {
    public RegionKey {
        Checks.dimension(dimension);
    }
}
