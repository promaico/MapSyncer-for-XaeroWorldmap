package io.github.spawnmap.client;

import static org.junit.jupiter.api.Assertions.*;

import io.github.spawnmap.client.RegionLoadQueue.Load;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RegionLoadQueueTest {
    static final int S = Integer.MAX_VALUE;

    @Test
    void drainsOneAtATimeInOrderWithoutDuplicates() {
        RegionLoadQueue q = new RegionLoadQueue();
        q.enqueue(new Load("null", S, 0, 0));
        q.enqueue(new Load("null", S, 1, 0));
        q.enqueue(new Load("null", S, 0, 0));
        assertEquals(2, q.size());
        assertEquals(Optional.of(new Load("null", S, 0, 0)), q.pollFor("null"));
        assertEquals(1, q.size());
        assertEquals(Optional.of(new Load("null", S, 1, 0)), q.pollFor("null"));
        assertEquals(Optional.empty(), q.pollFor("null"));
    }

    @Test
    void dimensionChangeClearsTheQueue() {
        RegionLoadQueue q = new RegionLoadQueue();
        q.enqueue(new Load("null", S, 0, 0));
        q.enqueue(new Load("null", S, 1, 0));
        assertEquals(Optional.empty(), q.pollFor("DIM-1"));
        assertEquals(0, q.size());
        assertEquals(Optional.empty(), q.pollFor("null"), "going back does not restore old entries");
    }

    @Test
    void enqueueForAnotherDimensionDropsOldEntries() {
        RegionLoadQueue q = new RegionLoadQueue();
        q.enqueue(new Load("null", S, 0, 0));
        q.enqueue(new Load("DIM-1", 3, 0, 0));
        assertEquals(1, q.size());
        assertEquals(Optional.of(new Load("DIM-1", 3, 0, 0)), q.pollFor("DIM-1"));
    }

    @Test
    void clearEmptiesEverything() {
        RegionLoadQueue q = new RegionLoadQueue();
        q.enqueue(new Load("null", S, 0, 0));
        q.clear();
        assertEquals(0, q.size());
        assertEquals(Optional.empty(), q.pollFor("null"));
    }
}
