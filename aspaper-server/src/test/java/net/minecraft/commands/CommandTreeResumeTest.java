package net.minecraft.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * When the live command tree is written to while the async pool reads it, the player must still get a tree: the build is
 * handed over once to the server thread, the only writer, and starts again from a snapshot taken THEN (a stale one would
 * bring back a command unregistered in between).
 */
class CommandTreeResumeTest {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** Throws the way the iteration of a live tree does when it is written to, as many times as asked. */
    private static final class FailsToListItsChildren extends LiteralCommandNode<String> {
        private final AtomicInteger failures;

        FailsToListItsChildren(final String name, final int failures) {
            super(name, null, source -> true, null, null, false);
            this.failures = new AtomicInteger(failures);
        }

        @Override
        public java.util.Collection<CommandNode<String>> getChildren() {
            if (this.failures.getAndDecrement() > 0) {
                throw new ConcurrentModificationException("the live tree was written to");
            }
            return super.getChildren();
        }
    }

    @SafeVarargs
    private static RootCommandNode<String> rootWith(final CommandNode<String>... children) {
        final RootCommandNode<String> root = new RootCommandNode<>();
        for (final CommandNode<String> child : children) {
            root.addChild(child);
        }
        return root;
    }

    private static LiteralCommandNode<String> literal(final String name) {
        return LiteralArgumentBuilder.<String>literal(name).build();
    }

    @Test
    void a_build_that_meets_a_write_hands_over_to_the_server_thread_and_starts_again_from_a_fresh_snapshot() {
        final RootCommandNode<String> stale = rootWith(literal("stale-only"), new FailsToListItsChildren("shared", 1));
        final RootCommandNode<String> live = rootWith(literal("fresh-only"));
        final List<Runnable> serverThreadQueue = new ArrayList<>();
        final List<RootCommandNode<String>> delivered = new ArrayList<>();
        final AtomicInteger freshSnapshots = new AtomicInteger();

        Commands.buildClientTree(
            stale, () -> "player", false, serverThreadQueue::add,
            () -> {
                freshSnapshots.incrementAndGet();
                return live; // the tree as it is when the server thread gets to it, not as it was
            },
            delivered::add
        );

        assertTrue(delivered.isEmpty(), "nothing is sent from the thread that met the write");
        assertEquals(1, serverThreadQueue.size(), "the build is handed to the server thread once");
        assertEquals(0, freshSnapshots.get(), "the snapshot is taken on the server thread, not before");

        serverThreadQueue.get(0).run(); // the server thread gets to it

        assertEquals(1, delivered.size(), "the player gets his tree");
        assertNotNull(delivered.get(0).getChild("fresh-only"));
        assertNull(delivered.get(0).getChild("stale-only"), "a command that left the tree meanwhile must not come back");
        assertEquals(1, freshSnapshots.get());
        assertEquals(1, serverThreadQueue.size(), "no further hand-over");
    }

    @Test
    void a_write_met_on_the_server_thread_is_not_the_race_and_is_not_retried() {
        final RootCommandNode<String> root = rootWith(new FailsToListItsChildren("broken", 1));
        final List<Runnable> serverThreadQueue = new ArrayList<>();
        final AtomicBoolean delivered = new AtomicBoolean();

        assertThrows(ConcurrentModificationException.class, () -> Commands.buildClientTree(
            root, () -> "player", true, serverThreadQueue::add, () -> root, tree -> delivered.set(true)
        ));

        assertTrue(serverThreadQueue.isEmpty(), "no loop");
        assertFalse(delivered.get());
    }

    @Test
    void a_build_that_meets_no_write_is_delivered_where_it_ran() {
        final RootCommandNode<String> root = rootWith(literal("plain"));
        final List<Runnable> serverThreadQueue = new ArrayList<>();
        final List<RootCommandNode<String>> delivered = new ArrayList<>();

        Commands.buildClientTree(root, () -> "player", false, serverThreadQueue::add, () -> root, delivered::add);

        assertEquals(1, delivered.size());
        assertNotNull(delivered.get(0).getChild("plain"));
        assertTrue(serverThreadQueue.isEmpty());
    }
}
