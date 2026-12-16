package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.withSettings;

import java.lang.reflect.Field;
import java.util.Set;
import net.minecraft.core.PositionAndRotation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.portal.TeleportTransition;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * Checkup 10.5.2 (Canvas 91e21cec / 2949565d): a container tied to a place is closed when its player is
 * teleported, a trade with a villager stops with it, and a menu a plugin opened stays open.
 * Paper 26.3 closes nothing on {@code ServerPlayer#teleport}: the menu is only revalidated by the next tick
 * ({@code stillValid}), and {@code Container#stillValidBlockEntity} compares positions, not worlds.
 */
@AllFeatures
class TeleportContainerGuardTest {

    private static final InventoryCloseEvent.Reason TELEPORT = InventoryCloseEvent.Reason.TELEPORT;

    private static ServerPlayer player() throws ReflectiveOperationException {
        ServerPlayer player = mock(ServerPlayer.class);
        InventoryMenu own = mock(InventoryMenu.class);
        Field inventoryMenu = Player.class.getDeclaredField("inventoryMenu");
        inventoryMenu.setAccessible(true);
        inventoryMenu.set(player, own);
        player.containerMenu = own;
        return player;
    }

    private static ServerPlayer playerWithChest(boolean reachable) throws ReflectiveOperationException {
        ServerPlayer player = player();
        ChestMenu chest = mock(ChestMenu.class);
        chest.checkReachable = reachable; // a mock skips the field initializer
        player.containerMenu = chest;
        return player;
    }

    @Test
    void a_chest_open_when_the_player_is_teleported_is_closed() throws ReflectiveOperationException {
        ServerPlayer player = playerWithChest(true);

        assertTrue(TeleportContainerGuard.teleporting(player));
        verify(player).closeContainer(TELEPORT);
    }

    @Test
    void a_menu_a_plugin_opened_stays_open_when_the_player_is_teleported() throws ReflectiveOperationException {
        // CraftHumanEntity#openInventory clears checkReachable: Typewriter and UiCore menus, cinematics that
        // teleport the player, keep their screen.
        ServerPlayer player = playerWithChest(false);

        assertFalse(TeleportContainerGuard.teleporting(player));
        verify(player, never()).closeContainer(any(InventoryCloseEvent.Reason.class));
    }

    @Test
    void a_player_with_only_its_own_inventory_is_left_alone() throws ReflectiveOperationException {
        ServerPlayer player = player();

        assertFalse(TeleportContainerGuard.teleporting(player));
        verify(player, never()).closeContainer(any(InventoryCloseEvent.Reason.class));
    }

    /** A real trade menu, closed the way ServerPlayer#closeContainer closes it: {@code removed} is run. */
    private static MerchantMenu tradeWith(Merchant villager, boolean reachable, ServerPlayer player) throws ReflectiveOperationException {
        Inventory inventory = mock(Inventory.class);
        doReturn(inventory).when(player).getInventory();
        MerchantMenu menu = new MerchantMenu(1, inventory, villager);
        menu.checkReachable = reachable;
        player.containerMenu = menu;
        doAnswer(call -> {
            player.containerMenu.removed(player);
            player.containerMenu = player.inventoryMenu;
            return null;
        }).when(player).closeContainer(any(InventoryCloseEvent.Reason.class));
        return menu;
    }

    @Test
    void a_trade_in_progress_stops_when_the_player_is_teleported() throws ReflectiveOperationException {
        Merchant villager = mock(Merchant.class);
        ServerPlayer player = player();
        tradeWith(villager, true, player);

        assertTrue(TeleportContainerGuard.teleporting(player));

        verify(villager).setTradingPlayer(null); // AbstractVillager#setTradingPlayer(null) is what ends the trade
        assertTrue(player.containerMenu == player.inventoryMenu);
    }

    @Test
    void a_trade_a_plugin_forced_open_goes_on_when_the_player_is_teleported() throws ReflectiveOperationException {
        Merchant villager = mock(Merchant.class);
        ServerPlayer player = player();
        MerchantMenu menu = tradeWith(villager, false, player);

        assertFalse(TeleportContainerGuard.teleporting(player));

        verify(villager, never()).setTradingPlayer(null);
        assertTrue(player.containerMenu == menu);
    }

    /**
     * The real {@code ServerPlayer#teleport}, within one world (CraftPlayer#teleport ends here, as do portals,
     * commands, and the evacuation of a Slime world before it is unloaded): the container is closed once the
     * event let the journey happen, and not when a listener cancelled it.
     */
    private static ServerPlayer teleportingPlayer(boolean reachable) throws ReflectiveOperationException {
        ServerPlayer player = mock(ServerPlayer.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        InventoryMenu own = mock(InventoryMenu.class);
        Field inventoryMenu = Player.class.getDeclaredField("inventoryMenu");
        inventoryMenu.setAccessible(true);
        inventoryMenu.set(player, own);
        ChestMenu chest = mock(ChestMenu.class);
        chest.checkReachable = reachable;
        player.containerMenu = chest;
        player.connection = mock(ServerGamePacketListenerImpl.class);
        ServerLevel level = mock(ServerLevel.class);
        doReturn(level).when(player).level();
        doReturn(false).when(player).isSleeping();
        doReturn(false).when(player).isRemoved();
        doReturn(PositionAndRotation.of(Vec3.ZERO, 0.0F, 0.0F)).when(player).getClientPositionAndRotation();
        doReturn(Vec3.ZERO).when(player).getKnownMovement();
        CraftPlayer bukkit = mock(CraftPlayer.class);
        doReturn(new org.bukkit.Location(null, 0, 0, 0)).when(bukkit).getLocation();
        doReturn(bukkit).when(player).getBukkitEntity();
        doNothing().when(player).removeVehicle();
        doNothing().when(player).closeContainer(any(InventoryCloseEvent.Reason.class)); // the close itself needs a CraftServer
        return player;
    }

    @Test
    void ServerPlayer_teleport_closes_a_chest_that_was_open() throws ReflectiveOperationException {
        ServerPlayer player = teleportingPlayer(true);
        ServerLevel level = player.level();
        TeleportTransition transition = new TeleportTransition(level, new Vec3(500.5, 64, 500.5), Vec3.ZERO, 0.0F, 0.0F,
            Set.of(), TeleportTransition.DO_NOTHING);

        player.teleport(transition);

        verify(player.connection).internalTeleport(any(), any()); // the journey was made
        verify(player).closeContainer(TELEPORT);
    }

    @Test
    void ServerPlayer_teleport_leaves_a_menu_a_plugin_opened() throws ReflectiveOperationException {
        ServerPlayer player = teleportingPlayer(false);
        ServerLevel level = player.level();
        TeleportTransition transition = new TeleportTransition(level, new Vec3(500.5, 64, 500.5), Vec3.ZERO, 0.0F, 0.0F,
            Set.of(), TeleportTransition.DO_NOTHING);

        player.teleport(transition);

        verify(player.connection).internalTeleport(any(), any()); // the journey was made
        verify(player, never()).closeContainer(any(InventoryCloseEvent.Reason.class));
    }
}
