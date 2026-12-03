package io.github.spawnmap.net;

import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Ruling R13: when a session may send a Request. One instance per player session; not thread-safe (server thread).
 *
 * <ul>
 *   <li>No Request before a Hello was sent.</li>
 *   <li>The first Request after each Hello is accepted. Only the server decides when to send a Hello (on join, and
 *       again when the offer changes for a player who is already online), so this grants nothing a client can
 *       trigger itself. Credits do not accumulate.</li>
 *   <li>No Request while one is in flight.</li>
 *   <li>Otherwise, after Done, at most one further Request per {@link #COOLDOWN_NANOS} (the client's manual sync),
 *       measured from the last Done.</li>
 * </ul>
 * Every rejection is meant to drop the session.
 */
public final class RequestPolicy {
    public static final long COOLDOWN_NANOS = 300L * 1_000_000_000L;
    /**
     * How long a Hello may stay unanswered before the server may send the next one. A client that wants nothing
     * never answers; a client that wants something answers within moments. Waiting this long keeps a new Hello from
     * crossing the Request for the previous one.
     */
    public static final long REGREET_GRACE_NANOS = 30L * 1_000_000_000L;

    private final LongSupplier clock;
    private boolean helloSent;
    private boolean credit;
    private boolean answered;
    private long lastHelloNanos;
    private boolean inFlight;
    private boolean doneOnce;
    private long lastDoneNanos;

    /** @param clock monotonic nanoseconds, e.g. {@code System::nanoTime} */
    public RequestPolicy(LongSupplier clock) {
        this.clock = clock;
    }

    public void onHelloSent() {
        helloSent = true;
        credit = true;
        answered = false;
        lastHelloNanos = clock.getAsLong();
    }

    /** Returns a German error text if a Request must be rejected now. */
    public Optional<String> check() {
        if (!helloSent) {
            return Optional.of("Anfrage ohne vorheriges Hello");
        }
        if (inFlight) {
            return Optional.of("Zweite Anfrage, während eine Lieferung läuft");
        }
        if (credit) {
            return Optional.empty();
        }
        if (doneOnce && clock.getAsLong() - lastDoneNanos < COOLDOWN_NANOS) {
            return Optional.of("Erneute Anfrage vor Ablauf von 300 Sekunden");
        }
        return Optional.empty();
    }

    public void onAccepted() {
        inFlight = true;
        credit = false;
        answered = true;
    }

    public void onDone() {
        inFlight = false;
        doneOnce = true;
        lastDoneNanos = clock.getAsLong();
    }

    public boolean inFlight() {
        return inFlight;
    }

    /**
     * Whether the server may send another Hello now: never during a delivery, and after a Hello only once it was
     * answered or {@link #REGREET_GRACE_NANOS} have passed.
     */
    public boolean mayRegreet() {
        if (!helloSent) {
            return true;
        }
        if (inFlight) {
            return false;
        }
        return answered || clock.getAsLong() - lastHelloNanos >= REGREET_GRACE_NANOS;
    }
}
