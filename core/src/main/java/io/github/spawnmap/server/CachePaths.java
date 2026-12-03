package io.github.spawnmap.server;

import com.mapsyncer.util.DimensionPathMapping;
import io.github.spawnmap.protocol.RegionKey;
import java.nio.file.Path;

/**
 * The one place that knows the server cache layout:
 * {@code <world>/spawnmap/cache/<xaeroDimFolder>/<layer|surface>/<rx>_<rz>.zip}.
 * Requires {@code DimensionPathMapping.getInstance().initialize(26)} to have run.
 */
public final class CachePaths {
    private CachePaths() {
    }

    public static Path spawnmapDir(Path worldDir) {
        return worldDir.resolve("spawnmap");
    }

    public static Path cacheRoot(Path worldDir) {
        return spawnmapDir(worldDir).resolve("cache");
    }

    /**
     * Scratch area of the generator: {@code <world>/spawnmap/staging}. A generation writes its region files below
     * {@code stagingRoot/<job>} (laid out like {@link #cacheRoot}, via {@link #regionFile}) and moves them into the
     * cache only when it finishes, so an aborted generation never touches the files the manifest names.
     */
    public static Path stagingRoot(Path worldDir) {
        return spawnmapDir(worldDir).resolve("staging");
    }

    public static Path manifestFile(Path worldDir) {
        return spawnmapDir(worldDir).resolve("manifest.json");
    }

    public static Path stateFile(Path worldDir) {
        return spawnmapDir(worldDir).resolve("state.json");
    }

    /** Never escapes {@code cacheRoot}; throws IllegalArgumentException otherwise. */
    public static Path regionFile(Path cacheRoot, RegionKey key) {
        if (cacheRoot == null || key == null) {
            throw new IllegalArgumentException("null argument");
        }
        String folder = DimensionPathMapping.getInstance().toXaeroDimension(key.dimension());
        if (!DimensionPathMapping.isSafeXaeroFolder(folder)) {
            throw new IllegalArgumentException("unsafe dimension folder: " + folder);
        }
        String layer = key.layer() == Integer.MAX_VALUE ? "surface" : Integer.toString(key.layer());
        Path p = cacheRoot.resolve(folder).resolve(layer).resolve(key.rx() + "_" + key.rz() + ".zip");
        Path nb = cacheRoot.toAbsolutePath().normalize();
        Path np = p.toAbsolutePath().normalize();
        if (!np.startsWith(nb) || np.equals(nb)) {
            throw new IllegalArgumentException("path escapes cache directory");
        }
        return p;
    }
}
