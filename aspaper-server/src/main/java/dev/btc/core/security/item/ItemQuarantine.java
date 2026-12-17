package dev.btc.core.security.item;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * 7.12: a carrier (a box, a bundle...) removed from an item the server built - when it is stored, or read back from storage -
 * is written as SNBT to {@code btc-quarantine/} at the root of the server before it is gone, one file per carrier, named by
 * the time and the component, so an admin can give back what other players had put in it. The text is made on the thread
 * that removes the carrier, the file is written by a thread of its own: no I/O on a thread of the game.
 */
public final class ItemQuarantine {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneId.systemDefault());
    private static final AtomicLong SEQUENCE = new AtomicLong();
    /** At most this many files waiting to be written: a burst of removals does not hold their text in memory without end. */
    private static final int MAX_PENDING = 64;
    private static final AtomicInteger PENDING = new AtomicInteger();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(task -> {
        final Thread thread = new Thread(task, "BTC item quarantine");
        thread.setDaemon(true);
        return thread;
    });
    /**
     * The values already written, by identity (weak keys): the item keeps its carrier in memory until it is read again, and
     * every save in between removes it again from what it writes.
     */
    private static final Cache<Object, Boolean> WRITTEN = CacheBuilder.newBuilder().weakKeys().maximumSize(1024).build();

    private ItemQuarantine() {
    }

    /** Where the files go: {@code btc-quarantine/} in the directory the server runs in. */
    public static Path directory() {
        return Path.of("btc-quarantine");
    }

    /**
     * Writes {@code snbt} for the carrier {@code component} removed during {@code source}. {@code removed}: the removed value,
     * written once whatever the number of saves that remove it.
     */
    public static void quarantine(final Object removed, final @Nullable String component, final String source, final String reason,
                                  final Supplier<String> snbt) {
        write(removed, component, () -> {
            final String holder = ItemSanitationContext.describeHolder();
            return "# BTC-CORE item quarantine (7.12): a carrier removed from an item because it is over the budget of the carriers\n"
                + "# component: " + component + "\n"
                + "# item: " + ItemSanitationContext.describeItem() + "\n"
                + "# holder: " + (holder == null ? "<unknown>" : holder) + "\n"
                + "# during: " + source + "\n"
                + "# reason: " + ItemSanitationContext.sanitize(reason) + "\n"
                + snbt.get() + "\n";
        });
    }

    /**
     * 7.12 Q1C: writes {@code snbt}, a whole item {@code itemId} of {@code holder} that could not be put back in its inventory
     * ({@code reason}). {@code item}: the item, written once.
     */
    public static void quarantineItem(final Object item, final String itemId, final String holder, final String reason, final Supplier<String> snbt) {
        write(item, "item-" + itemId, () -> "# BTC-CORE item quarantine (7.12 Q1C): an item of the server a creative client held only without what it could not send,\n"
            + "# which could not be put back in the inventory of its player\n"
            + "# item: " + itemId + "\n"
            + "# holder: " + holder + "\n"
            + "# reason: " + ItemSanitationContext.sanitize(reason) + "\n"
            + snbt.get() + "\n");
    }

    private static void write(final Object removed, final @Nullable String component, final Supplier<String> content) {
        if (WRITTEN.asMap().putIfAbsent(removed, Boolean.TRUE) != null) {
            return;
        }
        if (PENDING.incrementAndGet() > MAX_PENDING) {
            PENDING.decrementAndGet();
            LOGGER.warn("Item quarantine: {} files are already waiting to be written, the removed {} is only in the log", MAX_PENDING, component);
            return;
        }
        final String text;
        try {
            text = content.get();
        } catch (final RuntimeException failure) {
            PENDING.decrementAndGet();
            LOGGER.warn("Item quarantine: the removed {} could not be written as SNBT", component, failure);
            return;
        }
        final String name = STAMP.format(Instant.now()) + "-" + SEQUENCE.incrementAndGet() + "-" + fileSafe(component) + ".snbt";
        WRITER.execute(() -> {
            try {
                final Path directory = directory();
                Files.createDirectories(directory);
                final Path file = directory.resolve(name);
                Files.writeString(file, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                LOGGER.warn("Item quarantine: the removed {} is written to {}", component, file);
            } catch (final IOException failure) {
                LOGGER.error("Item quarantine: could not write {}", name, failure);
            } finally {
                PENDING.decrementAndGet();
            }
        });
    }

    /** Waits until every file asked for so far is written; {@code false} after {@code millis}. */
    public static boolean awaitIdle(final long millis) {
        try {
            WRITER.submit(() -> { }).get(millis, TimeUnit.MILLISECONDS);
            return true;
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (final ExecutionException | TimeoutException failure) {
            return false;
        }
    }

    private static String fileSafe(final @Nullable String component) {
        return component == null ? "unknown" : component.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
