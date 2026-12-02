package io.github.spawnmap.delivery;

import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.ProtocolException;

/** Bandwidth and concurrency limits. KBps means 1024 bytes per second. */
public record DeliveryLimits(int globalKBps, int perPlayerKBps, int maxConcurrentPlayers, int partSizeBytes) {
    public static final int MIN_KBPS = 16;
    public static final int MAX_KBPS = 65536;
    public static final int MIN_CONCURRENT = 1;
    public static final int MAX_CONCURRENT = 64;
    public static final int MIN_PART_BYTES = Limits.MIN_PART_BYTES;

    public DeliveryLimits {
        if (globalKBps < MIN_KBPS || globalKBps > MAX_KBPS) {
            throw new ProtocolException("globalKBps out of range");
        }
        if (perPlayerKBps < MIN_KBPS || perPlayerKBps > MAX_KBPS) {
            throw new ProtocolException("perPlayerKBps out of range");
        }
        if (maxConcurrentPlayers < MIN_CONCURRENT || maxConcurrentPlayers > MAX_CONCURRENT) {
            throw new ProtocolException("maxConcurrentPlayers out of range");
        }
        if (partSizeBytes < MIN_PART_BYTES || partSizeBytes > Limits.MAX_PART_BYTES) {
            throw new ProtocolException("partSizeBytes out of range");
        }
    }
}
