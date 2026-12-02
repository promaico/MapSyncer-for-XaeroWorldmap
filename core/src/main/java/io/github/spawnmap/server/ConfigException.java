package io.github.spawnmap.server;

/** Unchecked: thrown for invalid server config; the message is German, names the field and is meant for admins. */
public final class ConfigException extends RuntimeException {
    public ConfigException(String message) {
        super(message);
    }

    public ConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
