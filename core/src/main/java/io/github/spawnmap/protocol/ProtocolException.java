package io.github.spawnmap.protocol;

/** Thrown for any malformed or out-of-bounds protocol data. Unchecked so record constructors can validate. */
public final class ProtocolException extends RuntimeException {
    public ProtocolException(String message) {
        super(message);
    }

    public ProtocolException(String message, Throwable cause) {
        super(message, cause);
    }
}
