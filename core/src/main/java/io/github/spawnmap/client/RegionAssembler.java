package io.github.spawnmap.client;

import com.mapsyncer.util.HashUtils;
import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.RegionPart;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Collects region parts from an untrusted server. At most MAX_IN_FLIGHT keys are held (oldest evicted),
 * each bounded by Limits.MAX_REGION_BYTES. Any inconsistent sequence drops that key.
 */
public final class RegionAssembler {
    static final int MAX_IN_FLIGHT = 16;

    private final Map<RegionKey, Pending> pending = new LinkedHashMap<>();

    private static final class Pending {
        final String sha;
        final int totalSize;
        final int partCount;
        final byte[][] parts;
        int received;
        int partSize; // size of every non-final part; 0 until known

        Pending(RegionPart p) {
            sha = p.sha256Hex();
            totalSize = p.totalSize();
            partCount = p.partCount();
            parts = new byte[partCount][];
        }

        boolean matches(RegionPart p) {
            return sha.equals(p.sha256Hex()) && totalSize == p.totalSize() && partCount == p.partCount();
        }

        /** Checks the part length against the part-size rule and learns the common size if still unknown. */
        boolean lengthOk(int index, int len) {
            if (partCount == 1) {
                return len == totalSize;
            }
            boolean last = index == partCount - 1;
            if (partSize != 0) {
                int expected = last ? totalSize - (partCount - 1) * partSize : partSize;
                return len == expected;
            }
            if (last) {
                if (len < 1 || (totalSize - len) % (partCount - 1) != 0) {
                    return false;
                }
                int s = (totalSize - len) / (partCount - 1);
                if (s < len || s > Limits.MAX_PART_BYTES) {
                    return false;
                }
                partSize = s;
                return true;
            }
            if (len < 1 || len > Limits.MAX_PART_BYTES) {
                return false;
            }
            long rest = (long) totalSize - (long) (partCount - 1) * len;
            if (rest < 1 || rest > len) {
                return false;
            }
            partSize = len;
            return true;
        }
    }

    /** Returns the verified region bytes once every part has arrived, otherwise empty. */
    public synchronized Optional<byte[]> accept(RegionPart part) {
        RegionKey key = part.key();
        if (part.partIndex() < 0 || part.partIndex() >= part.partCount()) {
            return Optional.empty();
        }
        Pending st = pending.get(key);
        if (st != null && !st.matches(part)) {
            pending.remove(key);
            st = null;
        }
        if (st == null) {
            while (pending.size() >= MAX_IN_FLIGHT) {
                Iterator<RegionKey> it = pending.keySet().iterator();
                it.next();
                it.remove();
            }
            st = new Pending(part);
            pending.put(key, st);
        }
        if (st.parts[part.partIndex()] != null) {
            return Optional.empty();
        }
        if (!st.lengthOk(part.partIndex(), part.data().length)) {
            pending.remove(key);
            return Optional.empty();
        }
        st.parts[part.partIndex()] = part.data().clone();
        st.received++;
        if (st.received < st.partCount) {
            return Optional.empty();
        }
        pending.remove(key);
        byte[] full = new byte[st.totalSize];
        int off = 0;
        for (byte[] p : st.parts) {
            System.arraycopy(p, 0, full, off, p.length);
            off += p.length;
        }
        if (off != st.totalSize || !sha256Hex(full).equals(st.sha) || !HashUtils.isValidRegionZip(full)) {
            return Optional.empty();
        }
        return Optional.of(full);
    }

    public synchronized void reset() {
        pending.clear();
    }

    synchronized int inFlight() {
        return pending.size();
    }

    private static String sha256Hex(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
