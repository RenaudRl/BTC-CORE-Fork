package net.minecraft.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The tree sent to a player is built on the async command pool from the live dispatcher tree, while the server
 * thread may register commands. The build used a HashMap keyed by command nodes, whose hashCode() walks the
 * whole sub-tree: a registration during that walk threw a ConcurrentModificationException and the player never
 * got the packet (PaperMC/Paper#14581).
 */
class CommandTreeBuildTest {

    private final ExecutorService pool = Executors.newSingleThreadExecutor();

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void stopThePool() {
        this.pool.shutdownNow();
    }

    /** A node that stands still inside hashCode() until released, the way a long walk of the tree would. */
    private static final class SlowToHash extends LiteralCommandNode<Object> {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger hashCalls = new AtomicInteger();

        SlowToHash(final String name) {
            super(name, null, source -> true, null, null, false);
        }

        @Override
        public int hashCode() {
            this.hashCalls.incrementAndGet();
            this.entered.countDown();
            try {
                this.release.await(5, TimeUnit.SECONDS);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return super.hashCode();
        }
    }

    private static LiteralCommandNode<Object> literal(final String name) {
        return LiteralArgumentBuilder.<Object>literal(name).build();
    }

    @Test
    void a_command_registered_while_the_tree_is_being_built_does_not_cost_the_player_the_packet() throws Exception {
        final RootCommandNode<Object> live = new RootCommandNode<>();
        final SlowToHash slow = new SlowToHash("slow");
        live.addChild(slow);
        live.addChild(literal("other"));
        final Future<RootCommandNode<Object>> build = this.pool.submit(() -> Commands.buildUsableTree(live, new Object()));

        // With the old build the pool thread is now inside hashCode(), half way through the children of the root
        if (slow.entered.await(1, TimeUnit.SECONDS)) {
            live.addChild(literal("registered-meanwhile")); // the server thread registers a command
        }
        slow.release.countDown();

        final RootCommandNode<Object> built = build.get(5, TimeUnit.SECONDS); // a CME shows up here as an ExecutionException

        assertEquals(0, slow.hashCalls.get(), "building the client tree must not hash the live tree");
        assertNotNull(built.getChild("slow"));
        assertNotNull(built.getChild("other"));
    }

    @Test
    void a_redirect_points_at_the_converted_node_not_at_the_live_one() {
        final RootCommandNode<Object> live = new RootCommandNode<>();
        final LiteralCommandNode<Object> target = LiteralArgumentBuilder.<Object>literal("target")
            .then(LiteralArgumentBuilder.literal("leaf")).build();
        live.addChild(target);
        live.addChild(LiteralArgumentBuilder.<Object>literal("alias").redirect(target).build());

        final RootCommandNode<Object> built = Commands.buildUsableTree(live, new Object());

        assertNotNull(built.getChild("target").getChild("leaf"));
        assertSame(built.getChild("target"), built.getChild("alias").getRedirect());
    }

    @Test
    void a_redirect_to_the_live_root_leads_to_the_client_root_and_never_leaks_a_forbidden_command() {
        // As in Commands#sendCommands: the build starts from a COPY of the live root, while `execute ... run`
        // redirects to the live root itself
        final RootCommandNode<Object> live = new RootCommandNode<>();
        live.addChild(literal("open"));
        live.addChild(LiteralArgumentBuilder.<Object>literal("secret").requires(source -> false).build());
        live.addChild(LiteralArgumentBuilder.<Object>literal("execute")
            .then(LiteralArgumentBuilder.<Object>literal("run").redirect(live)).build());
        final RootCommandNode<Object> copy = new RootCommandNode<>();
        live.getChildren().forEach(copy::addChild);

        final RootCommandNode<Object> built = Commands.buildUsableTree(copy, new Object());

        final com.mojang.brigadier.tree.CommandNode<Object> run = built.getChild("execute").getChild("run");
        assertSame(built, run.getRedirect(), "`run` must redirect to the client root");
        assertNull(run.getChild("secret"), "a command the source may not use must not come back through the redirect");
        assertNull(built.getChild("secret"));
    }

    @Test
    void a_command_the_source_may_not_use_is_left_out() {
        final RootCommandNode<Object> live = new RootCommandNode<>();
        live.addChild(literal("open"));
        live.addChild(LiteralArgumentBuilder.<Object>literal("closed").requires(source -> false).build());

        final RootCommandNode<Object> built = Commands.buildUsableTree(live, new Object());

        assertNotNull(built.getChild("open"));
        assertNull(built.getChild("closed"));
    }
}
