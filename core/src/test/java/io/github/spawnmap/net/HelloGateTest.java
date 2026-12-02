package io.github.spawnmap.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.ProtocolException;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.Request;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HelloGateTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final RegionKey A = new RegionKey(OVERWORLD, Integer.MAX_VALUE, 0, 0);
    private static final RegionKey B = new RegionKey(OVERWORLD, Integer.MAX_VALUE, -1, 0);
    private static final RegionKey OUTSIDE = new RegionKey(OVERWORLD, Integer.MAX_VALUE, 50, 50);
    private static final Set<RegionKey> OFFERED = Set.of(A, B);

    @Test
    void vanillaClientIsNeverGreeted() {
        assertFalse(HelloGate.shouldGreet(false, false));
        assertFalse(HelloGate.shouldGreet(false, true));
    }

    @Test
    void nothingGeneratedMeansNoGreeting() {
        assertFalse(HelloGate.shouldGreet(true, true));
    }

    @Test
    void moddedClientWithDataIsGreeted() {
        assertTrue(HelloGate.shouldGreet(true, false));
    }

    @Test
    void validRequestPasses() {
        assertEquals(Optional.empty(), HelloGate.validateRequest(new Request(Limits.PROTOCOL_VERSION, List.of(A, B)), OFFERED, 0));
        assertEquals(Optional.empty(), HelloGate.validateRequest(new Request(Limits.PROTOCOL_VERSION, List.of()), OFFERED, 0));
    }

    @Test
    void rejectsWrongVersion() {
        assertTrue(HelloGate.validateRequest(new Request(2, List.of(A)), OFFERED, 0).isPresent());
    }

    @Test
    void rejectsKeyOutsideOffer() {
        assertTrue(HelloGate.validateRequest(new Request(Limits.PROTOCOL_VERSION, List.of(A, OUTSIDE)), OFFERED, 0).isPresent());
        assertTrue(HelloGate.validateRequest(new Request(Limits.PROTOCOL_VERSION, List.of(A)), Set.of(), 0).isPresent());
    }

    @Test
    void rejectsMoreThanMaxRegions() {
        List<RegionKey> keys = new ArrayList<>();
        for (int i = 0; i < Limits.MAX_REGIONS + 1; i++) {
            keys.add(new RegionKey(OVERWORLD, Integer.MAX_VALUE, i, 0));
        }
        // A Request with 4097 keys cannot even be constructed or decoded ...
        assertThrows(ProtocolException.class, () -> new Request(Limits.PROTOCOL_VERSION, keys));
        // ... and the gate rejects the largest legal list when the offer does not cover it.
        assertTrue(HelloGate.validateRequest(new Request(Limits.PROTOCOL_VERSION, keys.subList(0, Limits.MAX_REGIONS)), OFFERED, 0).isPresent());
    }

    @Test
    void rejectsSecondRequestWhileQueued() {
        assertTrue(HelloGate.validateRequest(new Request(Limits.PROTOCOL_VERSION, List.of(A)), OFFERED, 1).isPresent());
    }

    @Test
    void rejectsNullRequest() {
        assertTrue(HelloGate.validateRequest(null, OFFERED, 0).isPresent());
    }
}
