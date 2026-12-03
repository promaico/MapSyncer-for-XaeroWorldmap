package io.github.spawnmap.client;

import io.github.spawnmap.protocol.Request;

/** Sends the serverbound Request. Called on the client thread only. */
public interface ServerChannel {
    void send(Request request);
}
