package io.github.spawnmap.protocol;

public final class Limits {
    public static final int PROTOCOL_VERSION = 1;
    public static final int MAX_REGIONS = 4096;
    public static final int MAX_REGION_BYTES = 8 * 1024 * 1024;
    public static final int MAX_PART_BYTES = 256 * 1024;
    /** Smallest part size a sender may choose; bounds partCount per region. */
    public static final int MIN_PART_BYTES = 16 * 1024;
    public static final int MAX_PAYLOAD_BYTES = MAX_PART_BYTES + 1024;
    public static final int MAX_DIMENSION_CHARS = 128;
    /** Upper bound for Hello/Request buffers: MAX_REGIONS entries of worst-case size, with headroom. */
    public static final int MAX_LIST_MESSAGE_BYTES = 1024 * 1024;

    private Limits() {
    }
}
