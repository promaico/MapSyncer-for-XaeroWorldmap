package io.github.spawnmap.delivery;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TokenBucketTest {
    private static final long SECOND = 1_000_000_000L;

    @Test
    void startsFullDrainsAndRefills() {
        TokenBucket bucket = new TokenBucket(1024, 1024);
        assertTrue(bucket.tryTake(1024, 0));
        assertFalse(bucket.tryTake(1024, 0));
        assertFalse(bucket.tryTake(1024, SECOND / 2));
        assertTrue(bucket.tryTake(1024, SECOND));
    }

    @Test
    void doesNotOverflowAfterLongIdle() {
        TokenBucket bucket = new TokenBucket(1024, 1024);
        assertTrue(bucket.tryTake(1024, 0));
        long later = Long.MAX_VALUE / 2;
        assertTrue(bucket.tryTake(1024, later));
        assertFalse(bucket.tryTake(1, later));
        assertFalse(bucket.tryTake(1025, Long.MAX_VALUE));
    }

    @Test
    void refillIsCappedAtCapacity() {
        TokenBucket bucket = new TokenBucket(1024, 1024);
        assertTrue(bucket.tryTake(1024, 0));
        assertTrue(bucket.tryTake(1024, 10 * SECOND));
        assertFalse(bucket.tryTake(1, 10 * SECOND));
    }
}
