package dev.btc.core.slime;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The saves of Slime worlds still being written, by world name, whatever their source (6.10). The unload save of a
 * world is written on the save pool after the world has left the server; a lease made a new read of a world of a
 * shared source wait for it, but the {@code file} source of the islands holds none. Every read of a world by name, its
 * migration and the save of a copy of it wait here first, so that they never read the state before that save, nor
 * write under it.
 *
 * <p>Inspired by ScissorsMC/Scissors-ASP e27e02093b (GPL-3.0): {@code pendingSaves(worldName).join()} before a read,
 * a migration and the save of an unloaded world. Here the wait is bounded, and a read that would have to go past it is
 * refused rather than served the older state.
 */
public final class PendingSaves {

    private static final Logger LOGGER = LoggerFactory.getLogger(PendingSaves.class);

    /** Per world, the end of every save tracked for it so far; removed once it is over. */
    private final Map<String, CompletableFuture<Void>> byWorld = new ConcurrentHashMap<>();

    /**
     * Tracks {@code save} for {@code worldName}: from now on, {@link #await} waits for it and for every save tracked
     * before it, of this instance of the world or of an earlier one. Never blocks; any thread.
     */
    public void track(String worldName, CompletableFuture<?> save) {
        CompletableFuture<Void> ended = save.handle((ignored, failure) -> null); // a failed save was logged by its task
        CompletableFuture<Void> all = this.byWorld.compute(worldName,
            (name, earlier) -> earlier == null || earlier.isDone() ? ended : CompletableFuture.allOf(earlier, ended));
        all.whenComplete((ignored, failure) -> this.byWorld.remove(worldName, all));
    }

    /**
     * At a stop (A2): waits until every save tracked, of every world, has ended - all together, at most {@code timeout} in
     * all, never once per world. Blocking. The saves still being written when it gives up are logged in ERROR, by world.
     *
     * @return the names of the worlds whose save is still being written; empty when every one has landed
     */
    public List<String> awaitAll(Duration timeout) {
        Map<String, CompletableFuture<Void>> pending = Map.copyOf(this.byWorld);
        if (pending.isEmpty()) return List.of();
        try {
            CompletableFuture.allOf(pending.values().toArray(CompletableFuture[]::new)).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return List.of();
        } catch (TimeoutException stillWriting) {
            List<String> names = pending.entrySet().stream().filter(entry -> !entry.getValue().isDone()).map(Map.Entry::getKey).sorted().toList();
            LOGGER.error("The server is stopping and the last save of {} world(s) is still being written after {}: {}. If the process exits "
                + "now, those saves are cut short.", names.size(), timeout, names);
            return names;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return pending.entrySet().stream().filter(entry -> !entry.getValue().isDone()).map(Map.Entry::getKey).sorted().toList();
        } catch (ExecutionException unreachable) {
            return List.of(); // Never: every tracked save is handled into a normal completion.
        }
    }

    /**
     * Waits until every save tracked for {@code worldName} has ended, at most {@code timeout}. Blocking: call it where
     * blocking I/O is allowed, never on a thread that ticks a world.
     *
     * @throws IOException when a save is still being written after {@code timeout}: what the caller would read is
     *                     older than that save, and what it would write would be overwritten by it
     */
    public void await(String worldName, Duration timeout) throws IOException {
        CompletableFuture<Void> pending = this.byWorld.get(worldName);
        if (pending == null) return;
        try {
            pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException stillWriting) {
            LOGGER.error("World {} still has a save being written after {}: it is not read or written meanwhile, so that "
                + "the save is not lost.", worldName, timeout);
            throw new IOException("World " + worldName + " still has a save being written after " + timeout
                + ": try again once it has landed", stillWriting);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting for the save of world " + worldName);
        } catch (ExecutionException unreachable) {
            // Never: every tracked save is handled into a normal completion.
            throw new IOException(unreachable.getCause());
        }
    }
}
