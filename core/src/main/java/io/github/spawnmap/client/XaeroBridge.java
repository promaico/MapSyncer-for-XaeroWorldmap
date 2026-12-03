package io.github.spawnmap.client;

import java.nio.file.Path;
import java.util.Optional;

/**
 * The only way SpawnMap reaches Xaero's World Map. The mod implements it by reflection; Xaero is never a compile-time
 * dependency. Every method is called on the client thread only.
 */
public interface XaeroBridge {
    /** False if Xaero's World Map is absent or its internals did not match at init. The client is then inert. */
    boolean available();

    /**
     * The active Xaero map folder ("mw" directory) for the current server and the given Xaero dimension folder
     * ({@code null}, {@code DIM-1}, {@code DIM1}, {@code namespace$path}). Empty if it is not known (yet).
     */
    Optional<Path> mwDir(String xaeroDimFolder);

    /**
     * Asks Xaero to (re)load one region from disk. Returns true if it was reloaded, queued for loading, or Xaero will
     * pick the file up by itself (its region detection has not run yet); false if the map will only show it after the
     * next join. A queued load that fails later is reported through {@link ClientSession#onReloadFailed()}.
     */
    boolean reloadRegion(String xaeroDimFolder, int layer, int rx, int rz);
}
