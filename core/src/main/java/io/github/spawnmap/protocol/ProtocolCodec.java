package io.github.spawnmap.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Bounded binary codec. Every length/count is validated before any allocation. */
public final class ProtocolCodec {
    static final int TAG_HELLO = 1;
    static final int TAG_REQUEST = 2;
    static final int TAG_PART = 3;
    static final int TAG_DONE = 4;

    // minimum encoded sizes, used to reject counts that cannot fit in the remaining bytes
    private static final int MIN_KEY = 2 + 3 + 12;
    private static final int MIN_ENTRY = MIN_KEY + 64 + 4;

    private ProtocolCodec() {
    }

    public static byte[] encode(Hello m) {
        return write(TAG_HELLO, out -> {
            out.writeInt(m.protocolVersion());
            out.writeShort(m.regions().size());
            for (RegionEntry e : m.regions()) {
                writeKey(out, e.key());
                writeSha(out, e.sha256Hex());
                out.writeInt(e.size());
            }
        });
    }

    public static byte[] encode(Request m) {
        return write(TAG_REQUEST, out -> {
            out.writeInt(m.protocolVersion());
            out.writeShort(m.wanted().size());
            for (RegionKey k : m.wanted()) {
                writeKey(out, k);
            }
        });
    }

    public static byte[] encode(RegionPart m) {
        return write(TAG_PART, out -> {
            writeKey(out, m.key());
            writeSha(out, m.sha256Hex());
            out.writeInt(m.totalSize());
            out.writeInt(m.partIndex());
            out.writeInt(m.partCount());
            out.writeInt(m.data().length);
            out.write(m.data());
        });
    }

    public static byte[] encode(Done m) {
        return write(TAG_DONE, out -> {
            out.writeInt(m.sent());
            out.writeInt(m.failed());
        });
    }

    @SuppressWarnings("unchecked")
    public static <T> T decode(byte[] bytes, Class<T> type) throws ProtocolException {
        if (bytes == null || bytes.length < 1) {
            throw new ProtocolException("empty message");
        }
        int tag = tagOf(type);
        int max = (tag == TAG_HELLO || tag == TAG_REQUEST) ? Limits.MAX_LIST_MESSAGE_BYTES : Limits.MAX_PAYLOAD_BYTES;
        if (bytes.length > max) {
            throw new ProtocolException("message too large");
        }
        ByteArrayInputStream bin = new ByteArrayInputStream(bytes);
        DataInputStream in = new DataInputStream(bin);
        try {
            if (in.readUnsignedByte() != tag) {
                throw new ProtocolException("unexpected message tag");
            }
            Object result = switch (tag) {
                case TAG_HELLO -> readHello(in, bin);
                case TAG_REQUEST -> readRequest(in, bin);
                case TAG_PART -> readPart(in, bin);
                default -> new Done(in.readInt(), in.readInt());
            };
            if (bin.available() != 0) {
                throw new ProtocolException("trailing bytes");
            }
            return (T) result;
        } catch (ProtocolException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new ProtocolException("malformed message", e);
        }
    }

    private static int tagOf(Class<?> type) {
        if (type == Hello.class) return TAG_HELLO;
        if (type == Request.class) return TAG_REQUEST;
        if (type == RegionPart.class) return TAG_PART;
        if (type == Done.class) return TAG_DONE;
        throw new ProtocolException("unsupported type " + type);
    }

    private static Hello readHello(DataInputStream in, ByteArrayInputStream bin) throws IOException {
        int version = in.readInt();
        int n = count(in, bin, MIN_ENTRY);
        List<RegionEntry> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            RegionKey k = readKey(in);
            String sha = readSha(in);
            list.add(new RegionEntry(k, sha, in.readInt()));
        }
        return new Hello(version, list);
    }

    private static Request readRequest(DataInputStream in, ByteArrayInputStream bin) throws IOException {
        int version = in.readInt();
        int n = count(in, bin, MIN_KEY);
        List<RegionKey> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            list.add(readKey(in));
        }
        return new Request(version, list);
    }

    private static RegionPart readPart(DataInputStream in, ByteArrayInputStream bin) throws IOException {
        RegionKey key = readKey(in);
        String sha = readSha(in);
        int total = in.readInt();
        int index = in.readInt();
        int count = in.readInt();
        int len = in.readInt();
        if (len < 0 || len > Limits.MAX_PART_BYTES || len > bin.available()) {
            throw new ProtocolException("invalid part length");
        }
        byte[] data = new byte[len];
        in.readFully(data);
        return new RegionPart(key, sha, total, index, count, data);
    }

    private static int count(DataInputStream in, ByteArrayInputStream bin, int minEach) throws IOException {
        int n = in.readUnsignedShort();
        if (n > Limits.MAX_REGIONS) {
            throw new ProtocolException("too many regions");
        }
        if ((long) n * minEach > bin.available()) {
            throw new ProtocolException("truncated list");
        }
        return n;
    }

    private static void writeKey(DataOutputStream out, RegionKey k) throws IOException {
        byte[] d = k.dimension().getBytes(StandardCharsets.US_ASCII);
        out.writeShort(d.length);
        out.write(d);
        out.writeInt(k.layer());
        out.writeInt(k.rx());
        out.writeInt(k.rz());
    }

    private static RegionKey readKey(DataInputStream in) throws IOException {
        int len = in.readUnsignedShort();
        if (len < 1 || len > Limits.MAX_DIMENSION_CHARS) {
            throw new ProtocolException("invalid dimension length");
        }
        byte[] d = new byte[len];
        in.readFully(d);
        for (byte b : d) {
            if (b < 0) {
                throw new ProtocolException("invalid dimension id");
            }
        }
        return new RegionKey(new String(d, StandardCharsets.US_ASCII), in.readInt(), in.readInt(), in.readInt());
    }

    private static void writeSha(DataOutputStream out, String sha) throws IOException {
        out.write(sha.getBytes(StandardCharsets.US_ASCII));
    }

    private static String readSha(DataInputStream in) throws IOException {
        byte[] b = new byte[64];
        in.readFully(b);
        String s = new String(b, StandardCharsets.ISO_8859_1);
        Checks.sha(s);
        return s;
    }

    private interface Body {
        void write(DataOutputStream out) throws IOException;
    }

    private static byte[] write(int tag, Body body) {
        ByteArrayOutputStream bout = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bout)) {
            out.writeByte(tag);
            body.write(out);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bout.toByteArray();
    }
}
