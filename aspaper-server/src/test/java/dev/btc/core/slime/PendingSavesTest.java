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

    @Test
    void the_saves_of_another_world_are_not_waited_for() {
        PendingSaves saves = new PendingSaves();
        saves.track("btcsky_isle_nether_0002", new CompletableFuture<>());
        assertDoesNotThrow(() -> saves.await(ISLAND, Duration.ZERO));
    }
}
