package forge.ai;

/**
 * How long one AI player took over its decisions (plays at each priority, attacks, blocks). Used by the A/B testbench
 * to report the time an AI configuration costs; it only adds a nanoTime call per decision.
 */
public final class DecisionClock {
    private long totalNanos;
    private long count;
    private long maxNanos;
    /** Decisions that took at least 100 ms: the ones a player waits for. */
    private long slowCount;
    private long slowNanos;

    public synchronized void add(final long nanos) {
        totalNanos += nanos;
        count++;
        maxNanos = Math.max(maxNanos, nanos);
        if (nanos >= 100_000_000L) {
            slowCount++;
            slowNanos += nanos;
        }
    }

    public synchronized long getTotalNanos() {
        return totalNanos;
    }

    public synchronized long getCount() {
        return count;
    }

    public synchronized long getMaxNanos() {
        return maxNanos;
    }

    public synchronized long getSlowCount() {
        return slowCount;
    }

    public synchronized long getSlowNanos() {
        return slowNanos;
    }
}
