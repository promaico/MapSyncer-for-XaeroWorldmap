package io.github.spawnmap.area;

import com.mapsyncer.config.LayerPlan;

/** Which Xaero map layers SpawnMap generates per dimension. */
public final class MapLayers {
    /**
     * Nether cave layers 0..7 (Y 0..127, the space below the bedrock roof). Xaero's cave mode shows the 16-block
     * layer the player stands in, so every layer must exist for the map to show at every height. Each value is the
     * top Y of a layer ({@code layer * 16 + 15}).
     */
    static final int[] NETHER_CAVE_STARTS = {15, 31, 47, 63, 79, 95, 111, 127};

    private MapLayers() {
    }

    /** Nether: surface (above the roof) plus every cave layer below the roof. Everything else: surface only. */
    public static LayerPlan plan(String dimension) {
        if ("minecraft:the_nether".equals(dimension)) {
            return LayerPlan.mixed(NETHER_CAVE_STARTS);
        }
        return LayerPlan.surfaceOnly();
    }
}
