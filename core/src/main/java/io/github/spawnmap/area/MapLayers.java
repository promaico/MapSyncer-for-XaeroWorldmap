package io.github.spawnmap.area;

import com.mapsyncer.config.LayerPlan;
import com.mapsyncer.config.RegionGenerationPlanner;

/** Which Xaero map layers SpawnMap generates per dimension. */
public final class MapLayers {
    /** Nether cave layers 0..7 cover Y 0..127, the space below the bedrock roof. */
    static final int NETHER_CAVE_LAYERS = 8;

    /**
     * Cave start per nether layer. Xaero's cave mode starts at min(ceiling, feet + 4) of the player and files the
     * result under layer {@code start >> 4}, so the start varies inside a layer; the middle of each layer
     * ({@code layer * 16 + 8}) stays closest to what the player sees live. Depth is Xaero's default (see
     * {@link RegionGenerationPlanner#CAVE_LAYER_DEPTH}).
     */
    static final int[] NETHER_CAVE_STARTS = netherCaveStarts();

    private MapLayers() {
    }

    private static int[] netherCaveStarts() {
        int[] starts = new int[NETHER_CAVE_LAYERS];
        for (int layer = 0; layer < NETHER_CAVE_LAYERS; layer++) {
            starts[layer] = (layer << 4) + RegionGenerationPlanner.CAVE_START_OFFSET;
        }
        return starts;
    }

    /** Nether: surface (above the roof) plus every cave layer below the roof. Everything else: surface only. */
    public static LayerPlan plan(String dimension) {
        if ("minecraft:the_nether".equals(dimension)) {
            return LayerPlan.mixed(NETHER_CAVE_STARTS);
        }
        return LayerPlan.surfaceOnly();
    }
}
