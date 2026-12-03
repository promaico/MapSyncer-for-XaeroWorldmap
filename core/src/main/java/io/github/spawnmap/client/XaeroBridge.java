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
     * Asks Xaero to reload one region from disk. Returns true if it was reloaded or no reload is needed right now
     * (for example another dimension); false if a reload was needed and failed.
     */
    boolean reloadRegion(String xaeroDimFolder, int layer, int rx, int rz);
}
