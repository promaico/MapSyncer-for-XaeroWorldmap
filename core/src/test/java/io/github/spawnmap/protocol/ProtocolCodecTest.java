package io.github.spawnmap.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ProtocolCodecTest {
    static final String SHA = "ab".repeat(32);
    static final RegionKey KEY = new RegionKey("minecraft:overworld", Integer.MAX_VALUE, -3, 7);

    interface W { void w(DataOutputStream o) throws IOException; }

    static byte[] raw(W w) {
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            DataOutputStream o = new DataOutputStream(b);
            w.w(o);
            return b.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static void key(DataOutputStream o, String dim) throws IOException {
        o.writeShort(dim.length());
        o.write(dim.getBytes(StandardCharsets.US_ASCII));
        o.writeInt(1); o.writeInt(2); o.writeInt(3);
    }

    static byte[] part(String sha, int total, int idx, int cnt, int len, int actual) {
        return raw(o -> {
            o.writeByte(3);
            key(o, "minecraft:overworld");
            o.write(sha.getBytes(StandardCharsets.US_ASCII));
            o.writeInt(total); o.writeInt(idx); o.writeInt(cnt); o.writeInt(len);
            o.write(new byte[actual]);
        });
    }

    @Test
    void roundTrips() {
        Hello h = new Hello(1, List.of(new RegionEntry(KEY, SHA, 100), new RegionEntry(new RegionKey("a_b:c/d", -5, 0, 0), SHA, 0)));
        assertEquals(h, ProtocolCodec.decode(ProtocolCodec.encode(h), Hello.class));
        Request r = new Request(1, List.of(KEY, new RegionKey("minecraft:the_nether", 3, 1, 1)));
        assertEquals(r, ProtocolCodec.decode(ProtocolCodec.encode(r), Request.class));
        assertEquals(new Hello(1, List.of()), ProtocolCodec.decode(ProtocolCodec.encode(new Hello(1, List.of())), Hello.class));
        RegionPart p = new RegionPart(KEY, SHA, 300000, 1, 2, new byte[]{1, 2, 3});
        RegionPart p2 = ProtocolCodec.decode(ProtocolCodec.encode(p), RegionPart.class);
        assertEquals(p.key(), p2.key());
        assertArrayEquals(p.data(), p2.data());
        assertEquals(p.partIndex(), p2.partIndex());
        Done d = new Done(5, 2);
        assertEquals(d, ProtocolCodec.decode(ProtocolCodec.encode(d), Done.class));
    }

    @Test
    void rejectsTruncatedAndTrailing() {
        byte[] b = ProtocolCodec.encode(new Hello(1, List.of(new RegionEntry(KEY, SHA, 1))));
        for (int i = 0; i < b.length; i++) {
            int n = i;
            assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(Arrays.copyOf(b, n), Hello.class));
        }
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(Arrays.copyOf(b, b.length + 1), Hello.class));
        byte[] d = ProtocolCodec.encode(new Done(1, 1));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(Arrays.copyOf(d, d.length + 1), Done.class));
    }

    @Test
    void rejectsWrongTag() {
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(ProtocolCodec.encode(new Done(1, 1)), Hello.class));
    }

    @Test
    void rejectsRegionCount4097() {
        byte[] b = raw(o -> { o.writeByte(1); o.writeInt(1); o.writeShort(4097); o.write(new byte[200_000]); });
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(b, Hello.class));
        assertThrows(ProtocolException.class, () -> new Hello(1, java.util.Collections.nCopies(4097, new RegionEntry(KEY, SHA, 1))));
    }

    @Test
    void rejectsHugeCountWithoutData() {
        byte[] b = raw(o -> { o.writeByte(2); o.writeInt(1); o.writeShort(4096); });
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(b, Request.class));
    }

    @Test
    void rejectsBadParts() {
        assertDoesNotThrow(() -> ProtocolCodec.decode(part(SHA, 300000, 1, 2, 3, 3), RegionPart.class));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(SHA, Limits.MAX_REGION_BYTES + 1, 0, 1, 1, 1), RegionPart.class));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(SHA, 100, 1, 1, 1, 1), RegionPart.class));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(SHA, 100, 0, 2, 1, 1), RegionPart.class));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(SHA, 100, -1, 1, 1, 1), RegionPart.class));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(SHA, -1, 0, 1, 1, 1), RegionPart.class));
        // declared length larger than remaining bytes / limit
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(SHA, 100, 0, 1, 50, 1), RegionPart.class));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(SHA, 100, 0, 1, Integer.MAX_VALUE, 1), RegionPart.class));
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(SHA, 100, 0, 1, -1, 1), RegionPart.class));
        assertThrows(ProtocolException.class, () -> new RegionPart(KEY, SHA, 100, 0, 1, new byte[101]));
    }

    @Test
    void rejectsBadSha() {
        for (String bad : new String[]{"AB".repeat(32), "ab".repeat(31), "zz".repeat(32)}) {
            if (bad.length() == 64) {
                assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(part(bad, 100, 0, 1, 1, 1), RegionPart.class));
            }
            assertThrows(ProtocolException.class, () -> new RegionEntry(KEY, bad, 1));
        }
    }

    @Test
    void rejectsBadDimension() {
        assertThrows(ProtocolException.class, () -> new RegionKey("../x", 0, 0, 0));
        assertThrows(ProtocolException.class, () -> new RegionKey("a:" + "b".repeat(128), 0, 0, 0));
        assertThrows(ProtocolException.class, () -> new RegionKey("Minecraft:overworld", 0, 0, 0));
        byte[] b = raw(o -> { o.writeByte(2); o.writeInt(1); o.writeShort(1); key(o, "../x"); });
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(b, Request.class));
    }

    @Test
    void rejectsPathEscapingDimensions() {
        for (String bad : new String[]{"a:../../x", "..:x", ".:x", "a:/x", "a:x/", "a:x//y", "a:.", "a:x/./y"}) {
            assertThrows(ProtocolException.class, () -> new RegionKey(bad, 0, 0, 0), bad);
            byte[] b = raw(o -> { o.writeByte(2); o.writeInt(1); o.writeShort(1); key(o, bad); });
            assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(b, Request.class), bad);
        }
        for (String ok : new String[]{"pack:one/two", "minecraft:the_nether", "a.b:x..y/z.w"}) {
            RegionKey k = new RegionKey(ok, 0, 0, 0);
            Request r = new Request(1, List.of(k));
            assertEquals(r, ProtocolCodec.decode(ProtocolCodec.encode(r), Request.class));
        }
    }

    @Test
    void rejectsNegativeSize() {
        assertThrows(ProtocolException.class, () -> new RegionEntry(KEY, SHA, -1));
        byte[] b = raw(o -> {
            o.writeByte(1); o.writeInt(1); o.writeShort(1);
            key(o, "minecraft:overworld");
            o.write(SHA.getBytes(StandardCharsets.US_ASCII));
            o.writeInt(-1);
        });
        assertThrows(ProtocolException.class, () -> ProtocolCodec.decode(b, Hello.class));
        assertThrows(ProtocolException.class, () -> new Done(-1, 0));
    }

    @Test
    void fuzzOnlyThrowsProtocolException() {
        Random rnd = new Random(42);
        Class<?>[] types = {Hello.class, Request.class, RegionPart.class, Done.class};
        for (int i = 0; i < 10_000; i++) {
            byte[] b = new byte[rnd.nextInt(300)];
            rnd.nextBytes(b);
            if (b.length > 0 && rnd.nextBoolean()) b[0] = (byte) (1 + rnd.nextInt(4));
            for (Class<?> t : types) {
                try {
                    ProtocolCodec.decode(b, t);
                } catch (ProtocolException expected) {
                    // fine
                }
            }
        }
    }
}
