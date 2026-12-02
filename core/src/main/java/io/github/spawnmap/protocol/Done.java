package io.github.spawnmap.protocol;

public record Done(int sent, int failed) {
    public Done {
        if (sent < 0 || failed < 0) {
            throw new ProtocolException("negative count");
        }
    }
}
