package io.github.spawnmap.protocol;

public record RegionPart(RegionKey key, String sha256Hex, int totalSize, int partIndex, int partCount, byte[] data) {
    public RegionPart {
        if (key == null || data == null) {
            throw new ProtocolException("null field");
        }
        Checks.sha(sha256Hex);
        if (totalSize < 1 || totalSize > Limits.MAX_REGION_BYTES) {
            throw new ProtocolException("invalid totalSize");
        }
        int maxParts = (int) (((long) totalSize + Limits.MAX_PART_BYTES - 1) / Limits.MAX_PART_BYTES);
        if (partCount < 1 || partCount > maxParts) {
            throw new ProtocolException("invalid partCount");
        }
        if (partIndex < 0 || partIndex >= partCount) {
            throw new ProtocolException("invalid partIndex");
        }
        if (data.length > Limits.MAX_PART_BYTES || data.length > totalSize) {
            throw new ProtocolException("invalid part length");
        }
    }
}
