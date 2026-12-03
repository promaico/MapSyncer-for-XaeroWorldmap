package io.github.spawnmap.client;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Rate-limited queue of regions for Xaero to load (ruling R14, ported from upstream MapPacketHandler's
 * pendingRegionLoads/drainPendingLoadQueue). The caller drains at most one entry per client tick.
 * Entries belong to one dimension folder; when the current dimension changes the queue is cleared.
 * Not thread-safe: client thread only.
 */
public final class RegionLoadQueue {
    public record Load(String xaeroDimFolder, int layer, int rx, int rz) {
    }

    private final Set<Load> pending = new LinkedHashSet<>();
    private String dimension;

    /** Adds a region (duplicates are merged). Switches the queue to that dimension, dropping other entries. */
    public void enqueue(Load load) {
        onDimension(load.xaeroDimFolder());
        pending.add(load);
    }

    /** Clears the queue if the current dimension differs from the one the entries belong to. */
    public void onDimension(String currentFolder) {
        if (!Objects.equals(dimension, currentFolder)) {
            pending.clear();
            dimension = currentFolder;
        }
    }

    /** The next region if the player is still in its dimension; otherwise the queue is cleared and empty returned. */
    public Optional<Load> pollFor(String currentFolder) {
        onDimension(currentFolder);
        Iterator<Load> it = pending.iterator();
        if (!it.hasNext()) {
            return Optional.empty();
        }
        Load next = it.next();
        it.remove();
        return Optional.of(next);
    }

    public void clear() {
        pending.clear();
        dimension = null;
    }

    public int size() {
        return pending.size();
    }
}
