package io.github.spawnmap.protocol;

import java.util.List;

public record Request(int protocolVersion, List<RegionKey> wanted) {
    public Request {
        Checks.version(protocolVersion);
        if (wanted == null || wanted.size() > Limits.MAX_REGIONS) {
            throw new ProtocolException("too many regions");
        }
        wanted = List.copyOf(wanted);
    }
}
