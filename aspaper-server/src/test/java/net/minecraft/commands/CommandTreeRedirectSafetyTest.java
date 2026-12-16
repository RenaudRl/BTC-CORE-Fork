package net.minecraft.commands;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Security invariant of the client command tree: whatever the plugins register (twins, aliases of filtered commands,
 * dead redirect targets, forks, root redirects, namespaced commands, client substitutes), the tree handed to a player
 * never reaches a node of the server tree, and every node it reaches is one the player may use. The packet encoder
 * (ClientboundCommandsPacket#enumerateNodes) follows children AND redirects, so a server node hung anywhere in the
 * tree drags its whole sub-tree, redirects included, to the client.
 */
class CommandTreeRedirectSafetyTest {

    private static final String PLAYER = "player";
    private static final String ADMIN = "admin";
    private static final Predicate<String> ADMIN_ONLY = ADMIN::equals;

    private boolean sendNamespacedBefore;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void rememberTheNamespacedSetting() {
        this.sendNamespacedBefore = org.spigotmc.SpigotConfig.sendNamespaced;
    }

    @AfterEach
    void restoreTheNamespacedSetting() {
        org.spigotmc.SpigotConfig.sendNamespaced = this.sendNamespacedBefore;
    }

    private static LiteralArgumentBuilder<String> literal(final String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    /** What Commands#sendCommands hands to the build: a copy of the live root's children under a new root. */
    private static RootCommandNode<String> snapshot(final RootCommandNode<String> live) {
        final RootCommandNode<String> copy = new RootCommandNode<>();
        live.getChildren().forEach(copy::addChild);
        return copy;
    }

    /** Every node reachable from the seeds, following children and redirects as the packet encoder does, by identity. */
    @SafeVarargs
    private static Set<CommandNode<String>> reach(final CommandNode<String>... seeds) {
        final Set<CommandNode<String>> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        final Queue<CommandNode<String>> queue = new ArrayDeque<>(List.of(seeds));
        CommandNode<String> node;
        while ((node = queue.poll()) != null) {
            if (seen.add(node)) {
                queue.addAll(node.getChildren());
                if (node.getRedirect() != null) {
                    queue.add(node.getRedirect());
                }
            }
        }
        return seen;
    }

    /** From the client root nothing of the server tree is reachable, and everything reachable is usable by {@code source}. */
    private static void assertClosed(final RootCommandNode<String> built, final Set<CommandNode<String>> serverNodes, final String source) {
        for (final CommandNode<String> reached : reach(built)) {
            assertFalse(serverNodes.contains(reached), "the client tree reaches the server node `" + reached.getName() + "`");
            assertTrue(reached.canUse(source), "the client tree reaches `" + reached.getName() + "`, which " + source + " may not use");
        }
    }

    private static LiteralCommandNode<String> executeWithRunAndLoop(final RootCommandNode<String> liveRoot, final boolean adminOnly) {
        final LiteralCommandNode<String> execute = adminOnly ? literal("execute").requires(ADMIN_ONLY).build() : literal("execute").build();
        execute.addChild(literal("run").redirect(liveRoot).build());
        execute.addChild(literal("as").then(RequiredArgumentBuilder.<String, String>argument("targets", StringArgumentType.word()).redirect(execute)).build());
        return execute;
    }

    private void aTwinOfAConvertedNodeDoesNotOpenItsFilteredChildren(final String aliasName) {
        final RootCommandNode<String> live = new RootCommandNode<>();
        final LiteralArgumentBuilder<String> island = literal("island").then(literal("visit")).then(literal("admin").requires(ADMIN_ONLY));
        live.addChild(island.build());
        live.addChild(literal(aliasName).redirect(island.build()).build()); // equals() to `island`, not the same instance
        final RootCommandNode<String> copy = snapshot(live);

        final RootCommandNode<String> built = Commands.buildUsableTree(copy, PLAYER);

        assertNull(built.getChild("island").getChild("admin"));
        assertNotNull(built.getChild(aliasName), "the alias stays usable");
        assertNotNull(built.getChild(aliasName).getChild("visit"), "the alias keeps the branch the player may use");
        assertNull(built.getChild(aliasName).getChild("admin"), "the twin must not open the branch the player may not use");
        assertClosed(built, reach(live, copy), PLAYER);
    }

    @Test
    void a_structural_twin_sorted_after_its_target_does_not_open_the_admin_branch() {
        this.aTwinOfAConvertedNodeDoesNotOpenItsFilteredChildren("isle");
    }

    @Test
    void a_structural_twin_sorted_before_its_target_does_not_open_the_admin_branch() {
        this.aTwinOfAConvertedNodeDoesNotOpenItsFilteredChildren("is");
    }

    @Test
    void an_admin_still_gets_the_admin_branch_through_the_twin() {
        final RootCommandNode<String> live = new RootCommandNode<>();
        final LiteralArgumentBuilder<String> island = literal("island").then(literal("visit")).then(literal("admin").requires(ADMIN_ONLY));
        live.addChild(island.build());
        live.addChild(literal("isle").redirect(island.build()).build());

        final RootCommandNode<String> built = Commands.buildUsableTree(snapshot(live), ADMIN);

        assertNotNull(built.getChild("isle").getChild("admin"));
        assertNotNull(built.getChild("isle").getChild("visit"));
    }

    @Test
    void an_alias_without_requirement_of_a_filtered_command_reaches_nothing_the_player_may_not_use() {
        final RootCommandNode<String> live = new RootCommandNode<>();
        live.addChild(literal("open").build());
        live.addChild(literal("secret").requires(ADMIN_ONLY).build());
        final LiteralCommandNode<String> execute = executeWithRunAndLoop(live, true);
        live.addChild(execute);
        live.addChild(literal("foo").redirect(execute).build()); // a plugin alias that forgot the requirement
        final RootCommandNode<String> copy = snapshot(live);

        final RootCommandNode<String> built = Commands.buildUsableTree(copy, PLAYER);

        assertNull(built.getChild("execute"), "the player may not use execute itself");
        assertNull(built.getChild("secret"));
        assertNotNull(built.getChild("foo"));
        assertNotNull(built.getChild("foo").getChild("run"));
        assertSame(built, built.getChild("foo").getChild("run").getRedirect(), "`run` leads to the client root");
        assertClosed(built, reach(live, copy), PLAYER);
    }

    @Test
    void a_root_reached_through_a_dead_or_flattened_target_is_the_client_root() {
        final RootCommandNode<String> live = new RootCommandNode<>();
        live.addChild(literal("open").build());
        live.addChild(literal("secret").requires(ADMIN_ONLY).build());
        final LiteralCommandNode<String> dead = executeWithRunAndLoop(live, false); // never registered: its owner was removed
        live.addChild(literal("a").redirect(dead).build()); // flattened, the target is dead
        live.addChild(literal("b").redirect(live.getChild("a")).build()); // redirect to a node that was itself flattened
        final RootCommandNode<String> copy = snapshot(live);

        final RootCommandNode<String> built = Commands.buildUsableTree(copy, PLAYER);

        assertNotNull(built.getChild("a").getChild("run"));
        assertSame(built, built.getChild("a").getChild("run").getRedirect(), "the root behind a dead target is the client root");
        assertNotNull(built.getChild("b"));
        assertNull(built.getChild("secret"));
        assertClosed(built, reach(live, copy, dead), PLAYER);
    }

    @Test
    void a_namespaced_target_that_is_not_sent_does_not_open_its_filtered_children() {
        org.spigotmc.SpigotConfig.sendNamespaced = false;
        final RootCommandNode<String> live = new RootCommandNode<>();
        final LiteralCommandNode<String> namespaced = literal("ns:tool").then(literal("sub")).then(literal("secret-sub").requires(ADMIN_ONLY)).build();
        live.addChild(namespaced);
        live.addChild(literal("tool").redirect(namespaced).build());
        final RootCommandNode<String> copy = snapshot(live);

        final RootCommandNode<String> built = Commands.buildUsableTree(copy, PLAYER);

        assertNull(built.getChild("ns:tool"), "send-namespaced: false leaves the namespaced label out");
        assertNotNull(built.getChild("tool").getChild("sub"));
        assertNull(built.getChild("tool").getChild("secret-sub"), "the alias of the namespaced label must not open the admin branch");
        assertClosed(built, reach(live, copy), PLAYER);
    }

    @Test
    void a_fork_to_a_dead_execute_terminates_and_closes_on_the_converted_alias() {
        final RootCommandNode<String> live = new RootCommandNode<>();
        live.addChild(literal("secret").requires(ADMIN_ONLY).build());
        final LiteralCommandNode<String> dead = executeWithRunAndLoop(live, false); // `as <targets>` leads back to execute
        live.addChild(literal("fork").fork(dead, context -> List.of(context.getSource())).build());
        final RootCommandNode<String> copy = snapshot(live);

        final RootCommandNode<String> built = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> Commands.buildUsableTree(copy, PLAYER));

        final CommandNode<String> fork = built.getChild("fork");
        assertNotNull(fork);
        assertSame(fork, fork.getChild("as").getChild("targets").getRedirect(), "the loop closes on the converted node, not on the dead one");
        assertSame(built, fork.getChild("run").getRedirect());
        assertNull(built.getChild("secret"));
        assertClosed(built, reach(live, copy, dead), PLAYER);
    }

    @Test
    void a_redirect_to_a_node_replaced_by_its_client_substitute_follows_the_substitute() {
        final RootCommandNode<String> live = new RootCommandNode<>();
        final LiteralCommandNode<String> real = literal("real").then(literal("internal").requires(ADMIN_ONLY)).build();
        real.clientNode = literal("real").then(literal("public")).build();
        live.addChild(real);
        live.addChild(literal("zz").redirect(real).build()); // sorted after its target, the target is converted first
        final RootCommandNode<String> copy = snapshot(live);

        final RootCommandNode<String> built = Commands.buildUsableTree(copy, PLAYER);

        assertSame(built.getChild("real"), built.getChild("zz").getRedirect(), "the alias follows the substitute the client was given");
        assertNull(built.getChild("zz").getChild("internal"));
        assertClosed(built, reach(live, copy, real.clientNode), PLAYER);
    }

    @Test
    void the_client_tree_never_reaches_the_server_tree_whatever_the_plugins_registered() {
        for (final boolean sendNamespaced : new boolean[] {false, true}) {
            for (final String source : new String[] {PLAYER, ADMIN}) {
                org.spigotmc.SpigotConfig.sendNamespaced = sendNamespaced;
                final RootCommandNode<String> live = new RootCommandNode<>();
                live.addChild(literal("open").build());
                live.addChild(literal("secret").requires(ADMIN_ONLY).build());
                // twins, both orders
                final LiteralArgumentBuilder<String> island = literal("island").then(literal("visit")).then(literal("admin").requires(ADMIN_ONLY));
                live.addChild(island.build());
                live.addChild(literal("is").redirect(island.build()).build());
                live.addChild(literal("isle").redirect(island.build()).build());
                // execute, usable by the admin only, aliased without requirement, looped and forked
                final LiteralCommandNode<String> execute = executeWithRunAndLoop(live, true);
                live.addChild(execute);
                live.addChild(literal("foo").redirect(execute).build());
                live.addChild(literal("fork").fork(execute, context -> List.of(context.getSource())).build());
                // dead target
                final LiteralCommandNode<String> dead = executeWithRunAndLoop(live, false);
                live.addChild(literal("a").redirect(dead).build());
                live.addChild(literal("b").redirect(live.getChild("a")).build());
                // namespaced label and its alias
                final LiteralCommandNode<String> namespaced = literal("ns:tool").then(literal("sub")).then(literal("secret-sub").requires(ADMIN_ONLY)).build();
                live.addChild(namespaced);
                live.addChild(literal("tool").redirect(namespaced).build());
                // client substitute and its alias
                final LiteralCommandNode<String> real = literal("real").then(literal("internal").requires(ADMIN_ONLY)).build();
                real.clientNode = literal("real").then(literal("public")).build();
                live.addChild(real);
                live.addChild(literal("zz").redirect(real).build());
                final RootCommandNode<String> copy = snapshot(live);

                final RootCommandNode<String> built = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> Commands.buildUsableTree(copy, source));

                assertClosed(built, reach(live, copy, dead, real.clientNode), source);
            }
        }
    }
}
