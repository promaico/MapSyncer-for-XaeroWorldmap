package io.github.spawnmap.net;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class RequestPolicyTest {
    private static final long SECOND = 1_000_000_000L;
    private final AtomicLong now = new AtomicLong(42 * SECOND);
    private final RequestPolicy policy = new RequestPolicy(now::get);

    @Test
    void requestBeforeHelloIsRejected() {
        assertTrue(policy.check().isPresent());
    }

    @Test
    void firstRequestAfterHelloIsAccepted() {
        policy.onHelloSent();
        assertFalse(policy.check().isPresent());
        policy.onAccepted();
        assertTrue(policy.inFlight());
    }

    @Test
    void requestWhileInFlightIsRejected() {
        policy.onHelloSent();
        policy.onAccepted();
        assertTrue(policy.check().isPresent());
    }

    @Test
    void secondRequestRightAfterDoneIsRejectedThenAllowedAfterCooldown() {
        policy.onHelloSent();
        policy.onAccepted();
        now.addAndGet(5 * SECOND);
        policy.onDone();
        assertFalse(policy.inFlight());
        assertTrue(policy.check().isPresent());
        now.addAndGet(299 * SECOND);
        assertTrue(policy.check().isPresent());
        now.addAndGet(SECOND);
        assertFalse(policy.check().isPresent());
        policy.onAccepted();
        policy.onDone();
        assertTrue(policy.check().isPresent());
        now.addAndGet(RequestPolicy.COOLDOWN_NANOS);
        assertFalse(policy.check().isPresent());
    }

    @Test
    void everyHelloGrantsOneRequestEvenWithinTheCooldown() {
        policy.onHelloSent();
        policy.onAccepted();
        policy.onDone();
        assertTrue(policy.check().isPresent());
        policy.onHelloSent();
        assertFalse(policy.check().isPresent());
        policy.onAccepted();
        policy.onDone();
        assertTrue(policy.check().isPresent());
    }

    @Test
    void helloCreditsDoNotAccumulate() {
        policy.onHelloSent();
        policy.onHelloSent();
        policy.onAccepted();
        policy.onDone();
        assertTrue(policy.check().isPresent());
    }

    @Test
    void mayRegreetWithoutAnyHello() {
        assertTrue(policy.mayRegreet());
    }

    @Test
    void mayNotRegreetWhileAHelloIsUnansweredWithinTheGrace() {
        policy.onHelloSent();
        assertFalse(policy.mayRegreet());
        now.addAndGet(RequestPolicy.REGREET_GRACE_NANOS - 1);
        assertFalse(policy.mayRegreet());
        now.addAndGet(1);
        assertTrue(policy.mayRegreet());
    }

    @Test
    void mayNotRegreetWhileInFlightButAfterDone() {
        policy.onHelloSent();
        policy.onAccepted();
        now.addAndGet(RequestPolicy.REGREET_GRACE_NANOS);
        assertFalse(policy.mayRegreet());
        policy.onDone();
        assertTrue(policy.mayRegreet());
    }
}
