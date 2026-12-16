package dev.btc.core.security.item;

import com.mojang.logging.LogUtils;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;

/**
 * The line of the console for what is cut out of an item (an amplifier above the cap, a damage type that bypasses
 * invulnerability): one line every ten seconds, whatever the number of items, because a client can send them every tick.
 * From Scissors-ASP bef020abcd and 8394233615 (Telesphoreo, GPL-3.0).
 */
public final class ItemSanitationLog {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10L);
    private static final AtomicLong NEXT_WARNING = new AtomicLong();

    private ItemSanitationLog() {
    }

    public static void warn(final String message, final Object... arguments) {
        final long now = System.nanoTime();
        final long next = NEXT_WARNING.get();
        // nanoTime has any origin: compare by difference, and 0 stands for "never warned"
        if ((next == 0L || now - next >= 0L) && NEXT_WARNING.compareAndSet(next, now + INTERVAL_NANOS)) {
            LOGGER.warn(message, arguments);
        }
    }
}
