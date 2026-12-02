package io.github.spawnmap.net;

import io.github.spawnmap.protocol.Limits;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.function.Function;

/**
 * The four spawnmap:* play payloads. Each wraps the bytes of one {@link io.github.spawnmap.protocol.ProtocolCodec}
 * message; the codecs here only move bytes and enforce a per-channel size cap.
 *
 * <p>Caps (rulings R6/R10): Hello {@link Limits#MAX_LIST_MESSAGE_BYTES}, Part/Done {@link Limits#MAX_PAYLOAD_BYTES},
 * serverbound Request {@link #MAX_REQUEST_BYTES} (vanilla serverbound custom payload limit is 32767).
 *
 * <p>Decoding never throws for an oversized but well-framed array: the bytes are skipped and an empty array is
 * delivered, which {@code ProtocolCodec.decode} then rejects as malformed. That keeps a misbehaving peer from being
 * disconnected by a decoder exception; the receiver logs and drops the session instead.
 */
public final class Payloads {
    public static final String NAMESPACE = "spawnmap";
    public static final int MAX_REQUEST_BYTES = 32000;

    private Payloads() {
    }

    public record Hello(byte[] bytes) implements CustomPacketPayload {
        public static final Type<Hello> TYPE = newType("hello");
        public static final StreamCodec<RegistryFriendlyByteBuf, Hello> CODEC = codec(Limits.MAX_LIST_MESSAGE_BYTES, Hello::new, Hello::bytes);

        @Override
        public Type<Hello> type() {
            return TYPE;
        }
    }

    public record Request(byte[] bytes) implements CustomPacketPayload {
        public static final Type<Request> TYPE = newType("request");
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = codec(MAX_REQUEST_BYTES, Request::new, Request::bytes);

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    public record Part(byte[] bytes) implements CustomPacketPayload {
        public static final Type<Part> TYPE = newType("part");
        public static final StreamCodec<RegistryFriendlyByteBuf, Part> CODEC = codec(Limits.MAX_PAYLOAD_BYTES, Part::new, Part::bytes);

        @Override
        public Type<Part> type() {
            return TYPE;
        }
    }

    public record Done(byte[] bytes) implements CustomPacketPayload {
        public static final Type<Done> TYPE = newType("done");
        public static final StreamCodec<RegistryFriendlyByteBuf, Done> CODEC = codec(Limits.MAX_PAYLOAD_BYTES, Done::new, Done::bytes);

        @Override
        public Type<Done> type() {
            return TYPE;
        }
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> newType(String path) {
        return new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(NAMESPACE, path));
    }

    private static <T> StreamCodec<RegistryFriendlyByteBuf, T> codec(int max, Function<byte[], T> wrap, Function<T, byte[]> unwrap) {
        return StreamCodec.of(
            (buf, value) -> write(buf, unwrap.apply(value), max),
            buf -> wrap.apply(read(buf, max)));
    }

    private static void write(ByteBuf buf, byte[] bytes, int max) {
        if (bytes == null || bytes.length > max) {
            // senders check the size first; this is a last line of defence against exceeding the cap
            throw new IllegalArgumentException("spawnmap payload exceeds " + max + " bytes");
        }
        FriendlyByteBuf.writeByteArray(buf, bytes);
    }

    private static byte[] read(ByteBuf buf, int max) {
        int len = VarInt.read(buf);
        if (len < 0 || len > buf.readableBytes()) {
            throw new IllegalArgumentException("spawnmap payload length " + len + " does not match frame");
        }
        if (len > max) {
            buf.skipBytes(len);
            return new byte[0];
        }
        byte[] out = new byte[len];
        buf.readBytes(out);
        return out;
    }
}
