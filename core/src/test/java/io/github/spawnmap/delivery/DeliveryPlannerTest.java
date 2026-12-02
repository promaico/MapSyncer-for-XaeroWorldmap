package io.github.spawnmap.delivery;

import static org.junit.jupiter.api.Assertions.*;

import io.github.spawnmap.protocol.ProtocolException;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.RegionPart;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DeliveryPlannerTest {
    private static final long SECOND = 1_000_000_000L;
    private static final int PART = 16 * 1024;
    private static final String SHA = "a".repeat(64);
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    private final DeliveryLimits limits = new DeliveryLimits(64, 32, 2, PART);

    private static RegionPart part(String dim, int rx, int rz, int index, int count) {
        int total = count * PART;
        return new RegionPart(new RegionKey(dim, Integer.MAX_VALUE, rx, rz), SHA, total, index, count, new byte[PART]);
    }

    private static List<RegionPart> tenParts(int rx) {
        List<RegionPart> parts = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            parts.add(part(OVERWORLD, rx, 0, i, 10));
        }
        return parts;
    }

    @Test
    void limitsAreValidated() {
        assertThrows(ProtocolException.class, () -> new DeliveryLimits(15, 32, 2, PART));
        assertThrows(ProtocolException.class, () -> new DeliveryLimits(65537, 32, 2, PART));
        assertThrows(ProtocolException.class, () -> new DeliveryLimits(64, 15, 2, PART));
        assertThrows(ProtocolException.class, () -> new DeliveryLimits(64, 32, 0, PART));
        assertThrows(ProtocolException.class, () -> new DeliveryLimits(64, 32, 65, PART));
        assertThrows(ProtocolException.class, () -> new DeliveryLimits(64, 32, 2, PART - 1));
        assertThrows(ProtocolException.class, () -> new DeliveryLimits(64, 32, 2, 256 * 1024 + 1));
        assertDoesNotThrow(() -> new DeliveryLimits(16, 16, 1, 256 * 1024));
    }

    @Test
    void concurrencyAndBandwidthAreBounded() {
        DeliveryPlanner planner = new DeliveryPlanner(limits);
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID(), p3 = UUID.randomUUID();
        planner.enqueue(p1, tenParts(0));
        planner.enqueue(p2, tenParts(1));
        planner.enqueue(p3, tenParts(2));

        Map<UUID, Integer> counts = new HashMap<>();
        int total = 0;
        for (long t = 0; t <= 200_000_000L; t += 50_000_000L) {
            for (DeliveryPlanner.Send send : planner.poll(t)) {
                counts.merge(send.player(), 1, Integer::sum);
                total++;
            }
        }
        assertEquals(4, total);
        assertTrue(counts.getOrDefault(p1, 0) <= 2);
        assertTrue(counts.getOrDefault(p2, 0) <= 2);
        assertFalse(counts.containsKey(p3));
        int later = planner.poll(SECOND).size();
        assertTrue(later <= 4, "refill within one more second is bounded by the rate: " + later);
        assertFalse(planner.isFinished(p3));
    }

    @Test
    void removingPlayerFreesSlotImmediately() {
        DeliveryPlanner planner = new DeliveryPlanner(limits);
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID(), p3 = UUID.randomUUID();
        planner.enqueue(p1, tenParts(0));
        planner.enqueue(p2, tenParts(1));
        planner.enqueue(p3, tenParts(2));
        planner.poll(0);
        planner.removePlayer(p1);
        assertTrue(planner.isFinished(p1));
        boolean p3Sent = false;
        for (DeliveryPlanner.Send send : planner.poll(SECOND)) {
            p3Sent |= send.player().equals(p3);
        }
        assertTrue(p3Sent);
    }

    @Test
    void finishedPlayerFreesSlot() {
        DeliveryPlanner planner = new DeliveryPlanner(limits);
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID(), p3 = UUID.randomUUID();
        planner.enqueue(p1, List.of(part(OVERWORLD, 0, 0, 0, 1)));
        planner.enqueue(p2, tenParts(1));
        planner.enqueue(p3, tenParts(2));
        List<DeliveryPlanner.Send> first = planner.poll(0);
        assertTrue(first.stream().anyMatch(s -> s.player().equals(p1)));
        assertTrue(planner.isFinished(p1));
        assertFalse(planner.isFinished(p2));
        boolean p3Sent = false;
        for (long t = SECOND; t <= 3 * SECOND; t += SECOND) {
            for (DeliveryPlanner.Send send : planner.poll(t)) {
                p3Sent |= send.player().equals(p3);
            }
        }
        assertTrue(p3Sent);
    }

    @Test
    void cancelDimensionDropsOnlyThatDimension() {
        DeliveryPlanner planner = new DeliveryPlanner(new DeliveryLimits(1024, 1024, 4, PART));
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        planner.enqueue(a, List.of(part(OVERWORLD, 0, 0, 0, 1), part(NETHER, 0, 0, 0, 1)));
        planner.enqueue(b, List.of(part(NETHER, 1, 1, 0, 1)));
        planner.enqueue(c, List.of(part(OVERWORLD, 2, 2, 0, 1)));
        Set<UUID> affected = planner.cancelDimension(NETHER);
        assertEquals(Set.of(a, b), affected);
        assertTrue(planner.isFinished(b));
        List<DeliveryPlanner.Send> sends = planner.poll(0);
        assertEquals(2, sends.size());
        assertTrue(sends.stream().allMatch(s -> s.part().key().dimension().equals(OVERWORLD)));
    }

    @Test
    void ordersRegionsByDistanceThenPartsAscending() {
        DeliveryPlanner planner = new DeliveryPlanner(new DeliveryLimits(1024, 1024, 4, PART));
        UUID p = UUID.randomUUID();
        List<RegionPart> parts = new ArrayList<>();
        parts.add(part(OVERWORLD, 5, 5, 0, 2));
        parts.add(part(OVERWORLD, 5, 5, 1, 2));
        parts.add(part(OVERWORLD, 1, 0, 1, 2));
        parts.add(part(OVERWORLD, 1, 0, 0, 2));
        parts.add(part(OVERWORLD, 0, 0, 0, 1));
        planner.enqueue(p, parts);
        List<DeliveryPlanner.Send> sends = planner.poll(0);
        assertEquals(5, sends.size());
        int[][] expected = {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {5, 5, 0}, {5, 5, 1}};
        for (int i = 0; i < expected.length; i++) {
            RegionPart got = sends.get(i).part();
            assertEquals(expected[i][0], got.key().rx(), "i=" + i);
            assertEquals(expected[i][1], got.key().rz(), "i=" + i);
            assertEquals(expected[i][2], got.partIndex(), "i=" + i);
        }
        assertTrue(planner.isFinished(p));
    }

    @Test
    void reEnqueueAfterFinishDoesNotResetPlayerLimit() {
        DeliveryPlanner planner = new DeliveryPlanner(limits);
        UUID p = UUID.randomUUID();
        planner.enqueue(p, List.of(part(OVERWORLD, 0, 0, 0, 1)));
        assertEquals(1, planner.poll(0).size());
        assertTrue(planner.isFinished(p));
        planner.enqueue(p, tenParts(1));
        assertEquals(1, planner.poll(0).size(), "only the remaining tokens of the old bucket");
        assertEquals(0, planner.poll(0).size());
    }

    @Test
    void enqueueReplacesExistingParts() {
        DeliveryPlanner planner = new DeliveryPlanner(new DeliveryLimits(1024, 1024, 4, PART));
        UUID p = UUID.randomUUID();
        planner.enqueue(p, tenParts(0));
        planner.enqueue(p, List.of(part(OVERWORLD, 3, 3, 0, 1)));
        List<DeliveryPlanner.Send> sends = planner.poll(0);
        assertEquals(1, sends.size());
        assertEquals(3, sends.get(0).part().key().rx());
    }

    @Test
    void largePartStillProgressesWithSlowRate() {
        DeliveryPlanner planner = new DeliveryPlanner(new DeliveryLimits(16, 16, 1, 256 * 1024));
        UUID p = UUID.randomUUID();
        int total = 256 * 1024;
        planner.enqueue(p, List.of(new RegionPart(new RegionKey(OVERWORLD, Integer.MAX_VALUE, 0, 0), SHA, total, 0, 1, new byte[total])));
        assertEquals(1, planner.poll(0).size());
    }

    @Test
    void splitProducesFullPartsAndRemainder() {
        byte[] data = new byte[PART * 2 + 100];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) i;
        }
        RegionEntry entry = new RegionEntry(new RegionKey(OVERWORLD, Integer.MAX_VALUE, 0, 0), SHA, data.length);
        List<RegionPart> parts = DeliveryPlanner.split(entry, data, PART);
        assertEquals(3, parts.size());
        assertEquals(PART, parts.get(0).data().length);
        assertEquals(PART, parts.get(1).data().length);
        assertEquals(100, parts.get(2).data().length);
        for (int i = 0; i < 3; i++) {
            assertEquals(i, parts.get(i).partIndex());
            assertEquals(3, parts.get(i).partCount());
            assertEquals(data.length, parts.get(i).totalSize());
        }
        assertEquals(data[PART * 2], parts.get(2).data()[0]);
        assertEquals(1, DeliveryPlanner.split(new RegionEntry(entry.key(), SHA, PART), new byte[PART], PART).size());
    }

    @Test
    void splitRejectsBadInput() {
        RegionEntry entry = new RegionEntry(new RegionKey(OVERWORLD, Integer.MAX_VALUE, 0, 0), SHA, 10);
        assertThrows(ProtocolException.class, () -> DeliveryPlanner.split(entry, new byte[9], PART));
        assertThrows(ProtocolException.class, () -> DeliveryPlanner.split(entry, new byte[10], PART - 1));
        RegionEntry empty = new RegionEntry(entry.key(), SHA, 0);
        assertThrows(ProtocolException.class, () -> DeliveryPlanner.split(empty, new byte[0], PART));
    }

    @Test
    void pollRespectsPerCallPartCap() {
        // generous bandwidth: without the cap one poll would emit every queued part
        DeliveryPlanner planner = new DeliveryPlanner(new DeliveryLimits(65536, 65536, 4, PART));
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID();
        planner.enqueue(p1, tenParts(0));
        planner.enqueue(p2, tenParts(1));
        List<DeliveryPlanner.Send> first = planner.poll(0, 3);
        assertEquals(3, first.size());
        assertTrue(first.stream().anyMatch(s -> s.player().equals(p1)));
        assertTrue(first.stream().anyMatch(s -> s.player().equals(p2)));
        int total = first.size();
        for (int i = 0; i < 10 && total < 20; i++) {
            List<DeliveryPlanner.Send> sends = planner.poll(0, 3);
            assertTrue(sends.size() <= 3);
            total += sends.size();
        }
        assertEquals(20, total);
        assertTrue(planner.isFinished(p1) && planner.isFinished(p2));
        assertThrows(IllegalArgumentException.class, () -> planner.poll(0, 0));
    }
}
