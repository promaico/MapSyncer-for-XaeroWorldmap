package io.github.spawnmap.client;

import io.github.spawnmap.protocol.RegionKey;
import java.nio.file.Path;

/** Maps a region key to its file inside a Xaero map directory. */
public final class XaeroPaths {
    private XaeroPaths() {
    }

    /** Surface: mwDir/rx_rz.zip. Other layers: mwDir/caves/layer/rx_rz.zip. Never escapes mwDir. */
    public static Path regionFile(Path mwDir, RegionKey key) {
        if (mwDir == null || key == null) {
            throw new IllegalArgumentException("null argument");
        }
        String name = key.rx() + "_" + key.rz() + ".zip";
        Path p = key.layer() == Integer.MAX_VALUE
                ? mwDir.resolve(name)
                : mwDir.resolve("caves").resolve(Integer.toString(key.layer())).resolve(name);
        return requireInside(mwDir, p);
    }

    static Path requireInside(Path base, Path p) {
        Path nb = base.toAbsolutePath().normalize();
        Path np = p.toAbsolutePath().normalize();
        if (!np.startsWith(nb) || np.equals(nb)) {
            throw new IllegalArgumentException("path escapes map directory");
        }
        return p;
    }
}
