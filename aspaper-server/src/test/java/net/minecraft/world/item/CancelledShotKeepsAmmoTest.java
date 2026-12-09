package net.minecraft.world.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

/**
 * A plugin that cancels EntityShootBowEvent keeps the ammo: the arrow of a bow stays in the quiver and the bolt
 * of a crossbow stays loaded, instead of being consumed by a shot that never happened (PaperMC/Paper#12124).
 * The test sits in the package of the items because the shoot path is protected.
 */
class CancelledShotKeepsAmmoTest {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // The components of the items are bound when a server loads its data; the shot reads none of them.
        for (Item item : List.of(Items.BOW, Items.CROSSBOW, Items.ARROW)) {
            Holder.Reference<Item> holder = (Holder.Reference<Item>) BuiltInRegistries.ITEM.wrapAsHolder(item);
            holder.bindComponents(DataComponentMap.EMPTY);
        }
    }

    @Test
    void a_cancelled_bow_shot_keeps_the_arrow() {
        ItemStack quiver = new ItemStack(Items.ARROW, 5);

        boolean released = releaseBow(quiver, true);

        assertEquals(5, quiver.getCount());
        assertFalse(released, "a shot whose every event is cancelled is not a release");
    }

    @Test
    void an_accepted_bow_shot_takes_the_arrow() {
        ItemStack quiver = new ItemStack(Items.ARROW, 5);

        boolean released = releaseBow(quiver, false);

        assertEquals(4, quiver.getCount());
        assertTrue(released);
    }

    @Test
    void a_cancelled_crossbow_shot_keeps_the_bolt_loaded() {
        ItemStack crossbow = loadedCrossbow();

        fireCrossbow(crossbow, true);

        assertFalse(crossbow.get(DataComponents.CHARGED_PROJECTILES).isEmpty());
    }

    @Test
    void an_accepted_crossbow_shot_empties_the_crossbow() {
        ItemStack crossbow = loadedCrossbow();

        fireCrossbow(crossbow, false);

        assertTrue(crossbow.get(DataComponents.CHARGED_PROJECTILES).isEmpty());
    }

    @Test
    void an_accepted_crossbow_shot_unloads_the_bolt_even_when_a_plugin_keeps_the_item() {
        ItemStack crossbow = loadedCrossbow();

        fireCrossbow(crossbow, false, false, false);

        assertTrue(crossbow.get(DataComponents.CHARGED_PROJECTILES).isEmpty(), "setConsumeItem(false) must not leave a bolt that fires forever");
    }

    @Test
    void an_accepted_crossbow_shot_whose_bolt_fails_to_spawn_loses_the_bolt() {
        ItemStack crossbow = loadedCrossbow();

        fireCrossbow(crossbow, false, true, true);

        assertTrue(crossbow.get(DataComponents.CHARGED_PROJECTILES).isEmpty());
    }

    // --- plumbing -------------------------------------------------------------------------------------

    private static boolean releaseBow(ItemStack quiver, boolean cancelled) {
        ServerLevel level = level();
        ItemStack bow = new ItemStack(Items.BOW);
        Player player = player(level, bow);
        when(player.getProjectile(any())).thenReturn(quiver);
        try (MockedStatic<EnchantmentHelper> enchantments = enchantments();
             MockedStatic<CraftEventFactory> events = events(cancelled);
             MockedConstruction<Arrow> arrows = mockConstruction(Arrow.class)) {
            return bow.getItem().releaseUsing(bow, level, player, bow.getItem().getUseDuration(bow, player) - 20);
        }
    }

    private static void fireCrossbow(ItemStack crossbow, boolean cancelled) {
        fireCrossbow(crossbow, cancelled, true, false);
    }

    /** @param spawnFails the bolt the event hands back is the one shot, and it is removed on spawning */
    private static void fireCrossbow(ItemStack crossbow, boolean cancelled, boolean consume, boolean spawnFails) {
        ServerLevel level = level();
        Player player = player(level, crossbow);
        org.bukkit.craftbukkit.entity.CraftEntity bukkitBolt = mock(org.bukkit.craftbukkit.entity.CraftEntity.class);
        try (MockedStatic<EnchantmentHelper> enchantments = enchantments();
             MockedStatic<CraftEventFactory> events = events(cancelled, consume, spawnFails ? bukkitBolt : mock(org.bukkit.entity.Entity.class));
             MockedConstruction<Arrow> arrows = mockConstruction(Arrow.class, (arrow, context) -> {
                 if (spawnFails) {
                     when(arrow.getBukkitEntity()).thenReturn(bukkitBolt);
                     when(arrow.isRemoved()).thenReturn(true);
                 }
             })) {
            ((CrossbowItem) crossbow.getItem()).performShooting(level, player, InteractionHand.MAIN_HAND, crossbow, 3.15F, 1.0F, null);
        }
    }

    private static ItemStack loadedCrossbow() {
        ItemStack crossbow = new ItemStack(Items.CROSSBOW);
        crossbow.set(DataComponents.CHARGED_PROJECTILES, ChargedProjectiles.ofNonEmpty(List.of(new ItemStack(Items.ARROW))));
        return crossbow;
    }

    /** A level a mock: the field initializers of Level did not run, and the shot reads its random. */
    private static ServerLevel level() {
        ServerLevel level = mock(ServerLevel.class);
        when(level.getRandom()).thenReturn(RandomSource.create());
        return level;
    }

    private static Player player(ServerLevel level, ItemStack held) {
        Player player = mock(Player.class);
        when(player.level()).thenReturn(level);
        when(player.getUsedItemHand()).thenReturn(InteractionHand.MAIN_HAND);
        when(player.getItemInHand(any())).thenReturn(held);
        when(player.getUpVector(anyFloat())).thenReturn(new Vec3(0, 1, 0));
        when(player.getViewVector(anyFloat())).thenReturn(new Vec3(0, 0, 1));
        return player;
    }

    /** One projectile per draw, one ammo per projectile, no spread: the enchantments only matter to those. */
    private static MockedStatic<EnchantmentHelper> enchantments() {
        MockedStatic<EnchantmentHelper> enchantments = mockStatic(EnchantmentHelper.class);
        enchantments.when(() -> EnchantmentHelper.processProjectileCount(any(), any(), any(), anyInt())).thenReturn(1);
        enchantments.when(() -> EnchantmentHelper.processAmmoUse(any(), any(), any(), anyInt())).thenReturn(1);
        enchantments.when(() -> EnchantmentHelper.processProjectileSpread(any(), any(), any(), anyFloat())).thenReturn(0.0F);
        return enchantments;
    }

    private static MockedStatic<CraftEventFactory> events(boolean cancelled) {
        return events(cancelled, true, mock(org.bukkit.entity.Entity.class));
    }

    private static MockedStatic<CraftEventFactory> events(boolean cancelled, boolean consume, org.bukkit.entity.Entity projectile) {
        EntityShootBowEvent event = mock(EntityShootBowEvent.class);
        when(event.isCancelled()).thenReturn(cancelled);
        when(event.shouldConsumeItem()).thenReturn(consume);
        when(event.getProjectile()).thenReturn(projectile);
        MockedStatic<CraftEventFactory> events = mockStatic(CraftEventFactory.class);
        events.when(() -> CraftEventFactory.callEntityShootBowEvent(any(), any(), any(), any(), any(), anyFloat(), org.mockito.ArgumentMatchers.anyBoolean())).thenReturn(event);
        return events;
    }
}
