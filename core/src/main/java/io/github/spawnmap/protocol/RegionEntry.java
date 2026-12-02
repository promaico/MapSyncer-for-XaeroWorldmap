package io.github.spawnmap.protocol;

public record RegionEntry(RegionKey key, String sha256Hex, int size) {
    public RegionEntry {
        if (key == null) {
            throw new ProtocolException("null key");
        }
        Checks.sha(sha256Hex);
        if (size < 0 || size > Limits.MAX_REGION_BYTES) {
            throw new ProtocolException("invalid size");
        }
    }
}
