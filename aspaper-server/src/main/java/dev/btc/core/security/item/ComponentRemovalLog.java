package dev.btc.core.security.item;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.jspecify.annotations.Nullable;

/**
 * 7.12: the console line that says a component of an item was removed was limited to one a second for every type together,
 * so a client sending one oversized component in a loop hid every other removal, the legitimate ones included. Each type of
 * component now has its own line limit and its own counters, and a summary of what was removed (by type) is written once a
 * minute, at the first removal after the minute is over. Concurrent maps only: any thread may remove a component.
 */
public final class ComponentRemovalLog {

    private static final ComponentRemovalLog GLOBAL = new ComponentRemovalLog(TimeUnit.SECONDS.toNanos(1L), TimeUnit.MINUTES.toNanos(1L));

    private final long warnIntervalNanos;
    private final long summaryIntervalNanos;
    /** Next time each type may write its line; the keys are component ids of the registry, so the map stays small. */
    private final Map<String, AtomicLong> nextWarning = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> sinceStart = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> sinceSummary = new ConcurrentHashMap<>();
    private final AtomicLong nextSummary = new AtomicLong();

    public ComponentRemovalLog(final long warnIntervalNanos, final long summaryIntervalNanos) {
        this.warnIntervalNanos = warnIntervalNanos;
        this.summaryIntervalNanos = summaryIntervalNanos;
    }

    /** The log the sanitation of item components writes to. */
    public static ComponentRemovalLog global() {
        return GLOBAL;
    }

    /** Counts one removal of {@code type} at {@code now} (nanoTime); {@code true} when its line may be written now. */
    public boolean record(final String type, final long now) {
        this.sinceStart.computeIfAbsent(type, key -> new LongAdder()).increment();
        this.sinceSummary.computeIfAbsent(type, key -> new LongAdder()).increment();
        this.nextSummary.compareAndSet(0L, now + this.summaryIntervalNanos); // the first removal opens the first window
        final AtomicLong next = this.nextWarning.computeIfAbsent(type, key -> new AtomicLong(now));
        final long due = next.get();
        // nanoTime has any origin: compare by difference
        return now - due >= 0L && next.compareAndSet(due, now + this.warnIntervalNanos);
    }

    /**
     * The summary of the window that ended, when it is over and something was removed in it: one caller gets it, the window
     * starts again. {@code null} otherwise.
     */
    public @Nullable String summaryIfDue(final long now) {
        final long due = this.nextSummary.get();
        if (due == 0L || now - due < 0L || !this.nextSummary.compareAndSet(due, now + this.summaryIntervalNanos)) {
            return null;
        }
        final Map<String, Long> counts = new TreeMap<>();
        long total = 0L;
        for (final Map.Entry<String, LongAdder> entry : this.sinceSummary.entrySet()) {
            final long count = entry.getValue().sumThenReset();
            if (count > 0L) {
                counts.put(entry.getKey(), count);
                total += count;
            }
        }
        if (total == 0L) {
            return null;
        }
        final StringBuilder line = new StringBuilder("Item components removed for their weight in the last ")
            .append(TimeUnit.NANOSECONDS.toSeconds(this.summaryIntervalNanos)).append(" s (").append(total).append("):");
        counts.forEach((type, count) -> line.append(' ').append(type).append(' ').append(count).append(','));
        line.setLength(line.length() - 1);
        return line.toString();
    }

    /** For a test that reads the lines: every type may write its next line at once. */
    void clearLineLimits() {
        this.nextWarning.clear();
    }

    /** How many components of {@code type} were removed since the start. */
    public long removals(final String type) {
        final LongAdder count = this.sinceStart.get(type);
        return count == null ? 0L : count.sum();
    }
}
