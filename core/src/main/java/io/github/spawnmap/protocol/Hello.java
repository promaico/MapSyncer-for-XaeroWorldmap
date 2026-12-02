package io.github.spawnmap.protocol;

import java.util.List;

public record Hello(int protocolVersion, List<RegionEntry> regions) {
    public Hello {
        Checks.version(protocolVersion);
        if (regions == null || regions.size() > Limits.MAX_REGIONS) {
            throw new ProtocolException("too many regions");
        }
        regions = List.copyOf(regions);
    }
}
