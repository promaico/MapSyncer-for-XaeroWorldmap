package io.github.spawnmap.client;

import static org.junit.jupiter.api.Assertions.*;

import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.RegionPart;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

class RegionAssemblerTest {
    static final int PART = Limits.MIN_PART_BYTES;

    static RegionKey key(int i) {
        return new RegionKey("minecraft:overworld", Integer.MAX_VALUE, i, 0);
    }

    static byte[] zip(int size, long seed) {
        byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        b[0] = 0x50; b[1] = 0x4B; b[2] = 3; b[3] = 4;
        int e = size - 22;
        b[e] = 0x50; b[e + 1] = 0x4B; b[e + 2] = 5; b[e + 3] = 6;
        return b;
    }

    static String sha(byte[] b) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static List<RegionPart> parts(RegionKey k, byte[] full, String sha, int partSize) {
        int count = (full.length + partSize - 1) / partSize;
        List<RegionPart> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(new RegionPart(k, sha, full.length, i, count,
                    Arrays.copyOfRange(full, i * partSize, Math.min(full.length, (i + 1) * partSize))));
        }
        return out;
    }

    static Optional<byte[]> feed(RegionAssembler a, List<RegionPart> ps) {
        Optional<byte[]> last = Optional.empty();
        for (RegionPart p : ps) {
            last = a.accept(p);
        }
        return last;
    }

    @Test
    void assemblesInRandomOrder() {
        byte[] full = zip(PART * 5 + 123, 1);
        List<RegionPart> ps = parts(key(0), full, sha(full), PART);
        Collections.shuffle(ps, new Random(7));
        RegionAssembler a = new RegionAssembler();
        for (int i = 0; i < ps.size() - 1; i++) {
            assertTrue(a.accept(ps.get(i)).isEmpty());
        }
        assertArrayEquals(full, a.accept(ps.get(ps.size() - 1)).orElseThrow());
    }

    @Test
    void singlePartAssembles() {
        byte[] full = zip(5000, 2);
        assertArrayEquals(full, feed(new RegionAssembler(), parts(key(0), full, sha(full), PART)).orElseThrow());
    }

    @Test
    void duplicatePartIgnored() {
        byte[] full = zip(PART * 2 + 10, 3);
        List<RegionPart> ps = parts(key(0), full, sha(full), PART);
        RegionAssembler a = new RegionAssembler();
        assertTrue(a.accept(ps.get(0)).isEmpty());
        assertTrue(a.accept(ps.get(0)).isEmpty());
        assertTrue(a.accept(ps.get(1)).isEmpty());
        assertArrayEquals(full, a.accept(ps.get(2)).orElseThrow());
    }

    @Test
    void rejectsShaMismatchAndDropsState() {
        byte[] full = zip(PART * 2, 4);
        List<RegionPart> bad = parts(key(0), full, sha(new byte[] {1}), PART);
        RegionAssembler a = new RegionAssembler();
        assertTrue(feed(a, bad).isEmpty());
        assertEquals(0, a.inFlight());
        assertArrayEquals(full, feed(a, parts(key(0), full, sha(full), PART)).orElseThrow());
    }

    @Test
    void rejectsInvalidZip() {
        byte[] full = new byte[PART + 1];
        assertTrue(feed(new RegionAssembler(), parts(key(0), full, sha(full), PART)).isEmpty());
    }

    @Test
    void discardOnReset() {
        byte[] full = zip(PART * 2, 5);
        List<RegionPart> ps = parts(key(0), full, sha(full), PART);
        RegionAssembler a = new RegionAssembler();
        a.accept(ps.get(0));
        a.reset();
        assertEquals(0, a.inFlight());
        assertTrue(a.accept(ps.get(1)).isEmpty());
    }

    @Test
    void seventeenthKeyEvictsOldest() {
        RegionAssembler a = new RegionAssembler();
        byte[] full = zip(PART * 2, 6);
        for (int i = 0; i < 16; i++) {
            a.accept(parts(key(i), full, sha(full), PART).get(0));
        }
        assertEquals(16, a.inFlight());
        a.accept(parts(key(16), full, sha(full), PART).get(0));
        assertEquals(16, a.inFlight());
        // key 0 was evicted: its second part alone cannot complete it
        assertTrue(a.accept(parts(key(0), full, sha(full), PART).get(1)).isEmpty());
        // key 16 still completes
        assertArrayEquals(full, a.accept(parts(key(16), full, sha(full), PART).get(1)).orElseThrow());
    }

    @Test
    void mismatchingMetadataRestartsKey() {
        byte[] a1 = zip(PART * 2, 7);
        byte[] b1 = zip(PART * 3, 8);
        RegionAssembler a = new RegionAssembler();
        a.accept(parts(key(0), a1, sha(a1), PART).get(0));
        assertArrayEquals(b1, feed(a, parts(key(0), b1, sha(b1), PART)).orElseThrow());
    }

    @Test
    void inconsistentPartSizesDropKey() {
        byte[] full = zip(PART * 3, 9);
        String s = sha(full);
        RegionAssembler a = new RegionAssembler();
        assertTrue(a.accept(new RegionPart(key(0), s, full.length, 0, 3, Arrays.copyOfRange(full, 0, PART))).isEmpty());
        assertTrue(a.accept(new RegionPart(key(0), s, full.length, 1, 3,
                Arrays.copyOfRange(full, PART, 2 * PART + 1))).isEmpty());
        assertEquals(0, a.inFlight());
    }

    @Test
    void wrongFinalPartLengthDropsKey() {
        byte[] full = zip(PART * 2 + 100, 10);
        String s = sha(full);
        RegionAssembler a = new RegionAssembler();
        a.accept(new RegionPart(key(0), s, full.length, 0, 3, Arrays.copyOfRange(full, 0, PART)));
        // the final part must be exactly 100 bytes here
        assertTrue(a.accept(new RegionPart(key(0), s, full.length, 2, 3, new byte[99])).isEmpty());
        assertEquals(0, a.inFlight());
    }

    @Test
    void finalPartFirstThenOthers() {
        byte[] full = zip(PART * 3 + 7, 11);
        List<RegionPart> ps = parts(key(0), full, sha(full), PART);
        Collections.reverse(ps);
        assertArrayEquals(full, feed(new RegionAssembler(), ps).orElseThrow());
    }

    @Test
    void partIndexOutOfRangeIsRejectedByRecord() {
        assertThrows(RuntimeException.class,
                () -> new RegionPart(key(0), "a".repeat(64), 100, 2, 2, new byte[10]));
    }
}
