package dev.btc.core.security.item;

import static dev.btc.core.security.item.CreativeEchoTest.sentToClient;
import static dev.btc.core.security.item.CreativeEchoTest.serverBundle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.CraftRegistry;
import org.bukkit.support.DummyServerHelper;
import org.bukkit.support.RegistryHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 7.12 Q1C, security review of 7d456c3d5f: the item a creative packet took out of a slot, given back when it comes back without
 * what it could not send, lives only as long as the move it belongs to.
 */
class CreativeCarryTest {

    private static final int SLOT_A = 36;
    private static final int SLOT_B = 37;

    private final ItemComponentLimits before = ItemComponentLimits.current();
    private final ItemStack bundle = serverBundle("x");
    private CreativeInventory player;

    @BeforeAll
    static void registriesAndServer() {
        ClientWire.setUpRegistriesAndItemSanitizer();
        Bukkit.setServer(DummyServerHelper.setup());
        CraftRegistry.setMinecraftRegistry(RegistryHelper.registryAccess());
    }

    @BeforeEach
    void aBundleTakenUp() throws ReflectiveOperationException {
        ItemComponentLimits.configure(ItemComponentLimits.DEFAULTS);
        this.player = new CreativeInventory();
        this.player.put(SLOT_A, this.bundle);
        this.player.atTick(100);
        this.player.sends(SLOT_A, ItemStack.EMPTY);
    }

    @AfterEach
    void restore() {
        ItemComponentLimits.configure(this.before);
    }

    private void putDownInB() {
        this.player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(this.bundle)));
    }

    private boolean givenBackInB() {
        return ItemStack.matches(this.bundle, this.player.in(SLOT_B));
    }

    // ---- M1: the memory has a lifetime ----------------------------------------------------------------------------

    @Test
    void given_back_up_to_the_age_limit() throws ReflectiveOperationException {
        this.player.atTick(100 + CreativeCarry.MAX_AGE_TICKS);
        this.putDownInB();
        assertTrue(this.givenBackInB());
    }

    @Test
    void not_given_back_after_the_age_limit() throws ReflectiveOperationException {
        this.player.atTick(100 + CreativeCarry.MAX_AGE_TICKS + 1);
        this.putDownInB();
        assertFalse(this.givenBackInB(), "taken more than " + CreativeCarry.MAX_AGE_TICKS + " ticks ago");
        assertTrue(this.player.in(SLOT_B).get(DataComponents.BUNDLE_CONTENTS).isEmpty());
    }

    @Test
    void not_given_back_after_a_change_of_game_mode() {
        this.player.inMode(GameType.SURVIVAL); // a plugin may leave the abilities of creative to a player in another mode
        this.putDownInB();
        assertFalse(this.givenBackInB());
    }

    @Test
    void not_given_back_after_a_change_of_world() {
        this.player.inWorld(this.player.newLevel());
        this.putDownInB();
        assertFalse(this.givenBackInB());
    }

    @Test
    void not_given_back_after_a_death() {
        this.player.respawns();
        this.putDownInB();
        assertFalse(this.givenBackInB(), "a restored inventory would give the bundle a second time");
    }

    @Test
    void not_given_back_after_the_inventory_was_closed() {
        this.player.closesInventory();
        this.putDownInB();
        assertFalse(this.givenBackInB());
    }

    // ---- L1: the memory is let go once the item is put down, not before --------------------------------------------

    @Test
    void a_put_down_refused_by_a_plugin_keeps_the_item_for_the_next_one() {
        this.player.denyNextEvent();
        this.putDownInB();
        assertTrue(this.player.in(SLOT_B).isEmpty(), "the plugin refused it");

        this.putDownInB();

        assertTrue(this.givenBackInB(), "the bundle was let go before it was put down");
    }

    @Test
    void a_drop_held_back_by_the_spam_limiter_keeps_the_item_for_the_next_one() throws ReflectiveOperationException {
        final ItemStack skeleton = ClientWire.receivedInCreative(sentToClient(this.bundle));
        this.player.dropsThrottled(true);
        this.player.sends(-1, skeleton);
        assertTrue(this.player.dropped.isEmpty(), "the limiter held it back");

        this.player.dropsThrottled(false);
        this.player.sends(-1, ClientWire.receivedInCreative(sentToClient(this.bundle)));

        assertEquals(1, this.player.dropped.size());
        assertTrue(ItemStack.matches(this.bundle, this.player.dropped.getFirst()), "the bundle was let go before it was dropped");
    }
}
