package io.github.spawnmap.delivery;

/** Token bucket with an injected clock. Starts full. Not thread-safe. */
public final class TokenBucket {
    private static final long NANOS_PER_SECOND = 1_000_000_000L;
    private static final long MAX_RATE = 1L << 32;

    private final long ratePerSecond;
    private final long capacity;
    private long tokens;
    private long lastNanos;
    private boolean started;

    public TokenBucket(long ratePerSecond, long capacity) {
        if (ratePerSecond < 1 || ratePerSecond > MAX_RATE || capacity < 1) {
            throw new IllegalArgumentException("invalid rate or capacity");
        }
        this.ratePerSecond = ratePerSecond;
        this.capacity = capacity;
        this.tokens = capacity;
    }

    public boolean tryTake(long amount, long nowNanos) {
        if (amount < 0) {
            throw new IllegalArgumentException("negative amount");
        }
        return available(nowNanos) >= amount && consume(amount);
    }

    /** Tokens available at nowNanos (refills first). */
    public long available(long nowNanos) {
        refill(nowNanos);
        return tokens;
    }

    private boolean consume(long amount) {
        tokens -= amount;
        return true;
    }

    private void refill(long nowNanos) {
        if (!started) {
            started = true;
            lastNanos = nowNanos;
            return;
        }
        long elapsed = nowNanos - lastNanos;
        if (elapsed <= 0) {
            return;
        }
        long whole = elapsed / NANOS_PER_SECOND;
        long frac = elapsed % NANOS_PER_SECOND;
        long missing = capacity - tokens;
        long add;
        try {
            add = Math.addExact(Math.multiplyExact(whole, ratePerSecond), frac * ratePerSecond / NANOS_PER_SECOND);
        } catch (ArithmeticException e) {
            add = missing;
        }
        if (add <= 0) {
            return; // keep lastNanos so sub-token time is not lost
        }
        tokens = add >= missing ? capacity : tokens + add;
        lastNanos = nowNanos;
    }
}
