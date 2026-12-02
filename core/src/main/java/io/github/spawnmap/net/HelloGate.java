package io.github.spawnmap.net;

import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.Request;
import java.util.Optional;
import java.util.Set;

/** Pure handshake decisions, kept free of Minecraft classes so they can be unit-tested. */
public final class HelloGate {
    private HelloGate() {
    }

    /**
     * A Hello goes out only to a client that registered the spawnmap:hello channel (a vanilla client never does)
     * and only when there is something to offer.
     */
    public static boolean shouldGreet(boolean canReceiveHello, boolean manifestEmpty) {
        return canReceiveHello && !manifestEmpty;
    }

    /** Returns a (German, admin-facing) error text if the request must be rejected, otherwise empty. */
    public static Optional<String> validateRequest(Request req, Set<RegionKey> offered, int alreadyQueued) {
        if (req == null) {
            return Optional.of("Leere Anfrage");
        }
        if (alreadyQueued > 0) {
            return Optional.of("Zweite Anfrage, während noch " + alreadyQueued + " Lieferung(en) laufen");
        }
        if (req.protocolVersion() != Limits.PROTOCOL_VERSION) {
            return Optional.of("Protokollversion " + req.protocolVersion() + " statt " + Limits.PROTOCOL_VERSION);
        }
        if (req.wanted().size() > Limits.MAX_REGIONS) {
            return Optional.of("Zu viele Regionen angefragt: " + req.wanted().size());
        }
        for (RegionKey key : req.wanted()) {
            if (offered == null || !offered.contains(key)) {
                return Optional.of("Region wurde nicht angeboten: " + key);
            }
        }
        return Optional.empty();
    }
}
