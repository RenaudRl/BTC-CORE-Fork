package dev.btc.core.slime;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** 6.10: what a read of a Slime world waits for before it reads, by world name, whatever the source. */
class PendingSavesTest {

    private static final String ISLAND = "btcsky_isle_overworld_0001";
    private static final Duration SHORT = Duration.ofMillis(150);
    private static final long STILL_BLOCKED_MS = 300L;

    @Test
    void a_world_with_no_save_being_written_is_read_at_once() {
        PendingSaves saves = new PendingSaves();
        assertDoesNotThrow(() -> saves.await(ISLAND, Duration.ZERO));
    }

    @Test
    void a_save_still_written_past_the_timeout_refuses_the_read_rather_than_serve_the_older_state() {
        PendingSaves saves = new PendingSaves();
        saves.track(ISLAND, new CompletableFuture<>());

        IOException refused = assertThrows(IOException.class, () -> saves.await(ISLAND, SHORT));
        assertTrue(refused.getMessage().contains(ISLAND), "the refusal names the world: " + refused.getMessage());
    }

    @Test
    void a_read_waits_for_the_save_of_an_earlier_instance_too() throws Exception {
        PendingSaves saves = new PendingSaves();
        CompletableFuture<Void> unloadSave = new CompletableFuture<>(); // the instance that left the server
        CompletableFuture<Void> newerSave = new CompletableFuture<>(); // the instance loaded again since
        saves.track(ISLAND, unloadSave);
        saves.track(ISLAND, newerSave);
        newerSave.complete(null);

        CompletableFuture<Void> read = CompletableFuture.runAsync(() -> assertDoesNotThrow(() -> saves.await(ISLAND, Duration.ofSeconds(20))));
        Thread.sleep(STILL_BLOCKED_MS);
        assertFalse(read.isDone(), "the newer save has landed, the older one has not: the read still waits");

        unloadSave.completeExceptionally(new IOException("disk full")); // a failed save ends the wait as well: it was logged by its task
        read.get(20, TimeUnit.SECONDS);
    }

    /** A stop waits for the saves of every world, together: the unload save of an island written when the JVM exits is lost. */
    @Test
    void a_stop_waits_for_the_saves_of_every_world_together_and_names_those_still_written() throws Exception {
        PendingSaves saves = new PendingSaves();
        CompletableFuture<Void> lands = new CompletableFuture<>();
        saves.track(ISLAND, lands);
        saves.track("btcsky_isle_nether_0002", new CompletableFuture<>());
        saves.track("btcsky_isle_end_0003", new CompletableFuture<>());
        saves.track("btcsky_isle_end_0004", new CompletableFuture<>());
        CompletableFuture.delayedExecutor(80, TimeUnit.MILLISECONDS).execute(() -> lands.complete(null));

        long start = System.nanoTime();
        java.util.List<String> still = saves.awaitAll(Duration.ofMillis(400));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue(elapsedMs < 800, "three saves that never end are waited for together (400 ms), not one after the other: " + elapsedMs + " ms");
        assertTrue(elapsedMs >= 350, "but they are waited for: " + elapsedMs + " ms");
        assertTrue(java.util.Set.copyOf(still).equals(java.util.Set.of("btcsky_isle_nether_0002", "btcsky_isle_end_0003", "btcsky_isle_end_0004")),
            "the world that landed is not named, the others are: " + still);
    }

    @Test
    void a_stop_with_every_save_landed_does_not_wait() {
        PendingSaves saves = new PendingSaves();
        saves.track(ISLAND, CompletableFuture.completedFuture(null));
        assertTrue(saves.awaitAll(Duration.ofSeconds(20)).isEmpty());
        assertTrue(new PendingSaves().awaitAll(Duration.ofSeconds(20)).isEmpty(), "and with none at all");
    }

    @Test
    void the_saves_of_another_world_are_not_waited_for() {
        PendingSaves saves = new PendingSaves();
        saves.track("btcsky_isle_nether_0002", new CompletableFuture<>());
        assertDoesNotThrow(() -> saves.await(ISLAND, Duration.ZERO));
    }
}
