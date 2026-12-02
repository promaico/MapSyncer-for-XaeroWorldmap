package io.github.spawnmap.delivery;

import io.github.spawnmap.protocol.ProtocolException;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.RegionPart;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Decides each server tick which parts go to which player. Server thread only.
 *
 * <p>Buckets hold one second of rate, but at least one part, so a part larger than one second of
 * traffic (e.g. 256 KiB parts at 16 KBps) can still be sent.
 */
public final class DeliveryPlanner {
    public record Send(UUID player, RegionPart part) {
    }

    private static final Comparator<RegionPart> ORDER = Comparator
            .comparingLong((RegionPart p) -> distance(p.key()))
            .thenComparing(p -> p.key().dimension())
            .thenComparingInt(p -> p.key().layer())
            .thenComparingInt(p -> p.key().rx())
            .thenComparingInt(p -> p.key().rz())
            .thenComparingInt(RegionPart::partIndex);

    private static final class PlayerState {
        final ArrayDeque<RegionPart> queue;

        PlayerState(ArrayDeque<RegionPart> queue) {
            this.queue = queue;
        }
    }

    private final DeliveryLimits limits;
    private final TokenBucket global;
    /** Insertion order is the FIFO order. */
    private final Map<UUID, PlayerState> players = new LinkedHashMap<>();
    private final Set<UUID> active = new LinkedHashSet<>();
    /** Survives finish() so re-enqueueing cannot reset the per-player limit. Pruned once refilled. */
    private final Map<UUID, TokenBucket> buckets = new java.util.HashMap<>();
    private int rotation;

    public DeliveryPlanner(DeliveryLimits limits) {
        this.limits = limits;
        this.global = new TokenBucket(rate(limits.globalKBps()), capacity(limits.globalKBps(), limits.partSizeBytes()));
    }

    private static long rate(int kbps) {
        return kbps * 1024L;
    }

    private static long capacity(int kbps, int partSize) {
        return Math.max(rate(kbps), partSize);
    }

    private static long distance(RegionKey key) {
        long x = key.rx() * 512L + 256;
        long z = key.rz() * 512L + 256;
        return x * x + z * z;
    }

    /** Replaces any queued parts of the player. Parts are re-ordered by region distance, then part index. */
    public void enqueue(UUID player, List<RegionPart> parts) {
        List<RegionPart> sorted = new ArrayList<>(parts);
        sorted.sort(ORDER);
        ArrayDeque<RegionPart> queue = new ArrayDeque<>(sorted);
        PlayerState existing = players.get(player);
        if (existing != null) {
            existing.queue.clear();
            existing.queue.addAll(queue);
            if (queue.isEmpty()) {
                finish(player);
            }
            return;
        }
        if (!queue.isEmpty()) {
            players.put(player, new PlayerState(queue));
        }
    }

    public void removePlayer(UUID player) {
        buckets.remove(player);
        players.remove(player);
        active.remove(player);
    }

    public Set<UUID> cancelDimension(String dimension) {
        Set<UUID> affected = new LinkedHashSet<>();
        for (Iterator<Map.Entry<UUID, PlayerState>> it = players.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, PlayerState> entry = it.next();
            if (entry.getValue().queue.removeIf(p -> p.key().dimension().equals(dimension))) {
                affected.add(entry.getKey());
            }
            if (entry.getValue().queue.isEmpty()) {
                active.remove(entry.getKey());
                it.remove();
            }
        }
        return affected;
    }

    /** True when the player has nothing left to send (including players never queued). */
    public boolean isFinished(UUID player) {
        return !players.containsKey(player);
    }

    public List<Send> poll(long nowNanos) {
        return poll(nowNanos, Integer.MAX_VALUE);
    }

    /** Like {@link #poll(long)}, but returns at most {@code maxParts} sends (bounds per-tick work). */
    public List<Send> poll(long nowNanos, int maxParts) {
        if (maxParts < 1) {
            throw new IllegalArgumentException("maxParts must be positive");
        }
        activate();
        List<Send> out = new ArrayList<>();
        if (active.isEmpty()) {
            return out;
        }
        int size = limits.partSizeBytes();
        boolean progress = true;
        while (progress && out.size() < maxParts) {
            progress = false;
            List<UUID> order = new ArrayList<>(active);
            int start = rotation % order.size();
            for (int i = 0; i < order.size() && out.size() < maxParts; i++) {
                UUID id = order.get((start + i) % order.size());
                PlayerState state = players.get(id);
                if (state == null || state.queue.isEmpty()) {
                    continue;
                }
                RegionPart next = state.queue.peekFirst();
                long cost = next.data().length;
                TokenBucket bucket = buckets.computeIfAbsent(id, k -> new TokenBucket(rate(limits.perPlayerKBps()), capacity(limits.perPlayerKBps(), size)));
                if (bucket.available(nowNanos) < cost || global.available(nowNanos) < cost) {
                    continue;
                }
                bucket.tryTake(cost, nowNanos);
                global.tryTake(cost, nowNanos);
                state.queue.pollFirst();
                out.add(new Send(id, next));
                progress = true;
            }
        }
        rotation++;
        long fullAt = capacity(limits.perPlayerKBps(), size);
        buckets.entrySet().removeIf(e -> !players.containsKey(e.getKey()) && e.getValue().available(nowNanos) >= fullAt);
        for (UUID id : new ArrayList<>(active)) {
            PlayerState state = players.get(id);
            if (state != null && state.queue.isEmpty()) {
                finish(id);
            }
        }
        activate();
        return out;
    }

    private void finish(UUID player) {
        players.remove(player);
        active.remove(player);
    }

    private void activate() {
        if (active.size() >= limits.maxConcurrentPlayers()) {
            return;
        }
        for (UUID id : players.keySet()) {
            if (active.size() >= limits.maxConcurrentPlayers()) {
                return;
            }
            active.add(id);
        }
    }

    /** Splits a region zip into parts: every part but the last has exactly partSize bytes. */
    public static List<RegionPart> split(RegionEntry entry, byte[] data, int partSize) {
        if (entry == null || data == null) {
            throw new ProtocolException("null argument");
        }
        if (partSize < DeliveryLimits.MIN_PART_BYTES || partSize > io.github.spawnmap.protocol.Limits.MAX_PART_BYTES) {
            throw new ProtocolException("partSize out of range");
        }
        if (data.length != entry.size()) {
            throw new ProtocolException("data length does not match entry size");
        }
        if (data.length < 1) {
            throw new ProtocolException("empty region");
        }
        int count = (int) (((long) data.length + partSize - 1) / partSize);
        List<RegionPart> parts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int from = i * partSize;
            int to = Math.min(data.length, from + partSize);
            parts.add(new RegionPart(entry.key(), entry.sha256Hex(), data.length, i, count, Arrays.copyOfRange(data, from, to)));
        }
        return parts;
    }
}
