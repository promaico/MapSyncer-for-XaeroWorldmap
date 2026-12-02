package io.github.spawnmap.net;

import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Ruling R13: when a session may send a Request. One instance per player session; not thread-safe (server thread).
 *
 * <ul>
 *   <li>No Request before the Hello was sent.</li>
 *   <li>The first Request after the Hello is accepted.</li>
 *   <li>No Request while one is in flight.</li>
 *   <li>After Done, at most one further Request per {@link #COOLDOWN_NANOS} (the client's manual sync), measured
 *       from the last Done.</li>
 * </ul>
 * Every rejection is meant to drop the session.
 */
public final class RequestPolicy {
    public static final long COOLDOWN_NANOS = 300L * 1_000_000_000L;

    private final LongSupplier clock;
    private boolean helloSent;
    private boolean inFlight;
    private boolean doneOnce;
    private long lastDoneNanos;

    /** @param clock monotonic nanoseconds, e.g. {@code System::nanoTime} */
    public RequestPolicy(LongSupplier clock) {
        this.clock = clock;
    }

    public void onHelloSent() {
        helloSent = true;
    }

    /** Returns a German error text if a Request must be rejected now. */
    public Optional<String> check() {
        if (!helloSent) {
            return Optional.of("Anfrage ohne vorheriges Hello");
        }
        if (inFlight) {
            return Optional.of("Zweite Anfrage, während eine Lieferung läuft");
        }
        if (doneOnce && clock.getAsLong() - lastDoneNanos < COOLDOWN_NANOS) {
            return Optional.of("Erneute Anfrage vor Ablauf von 300 Sekunden");
        }
        return Optional.empty();
    }

    public void onAccepted() {
        inFlight = true;
    }

    public void onDone() {
        inFlight = false;
        doneOnce = true;
        lastDoneNanos = clock.getAsLong();
    }

    public boolean inFlight() {
        return inFlight;
    }
}
