package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.google.common.collect.ImmutableList;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.InventoryMenu;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * Checkup 2.3.7 ("Ikea" dupe): a player who gets into or out of a vehicle with a container open has it closed.
 * The wiring in {@code Entity#startRiding} and {@code Entity#removePassenger} is played on the bench (a bot opens
 * a chest, mounts a boat, then clicks); this test holds the decision.
 */
@AllFeatures
class VehicleContainerGuardTest {

    private static ServerPlayer playerWith(boolean foreignContainerOpen) throws ReflectiveOperationException {
        return playerWith(foreignContainerOpen, true);
    }

    private static ServerPlayer playerWith(boolean foreignContainerOpen, boolean reachable) throws ReflectiveOperationException {
        ServerPlayer player = mock(ServerPlayer.class);
        InventoryMenu own = mock(InventoryMenu.class);
        Field inventoryMenu = Player.class.getDeclaredField("inventoryMenu");
        inventoryMenu.setAccessible(true);
        inventoryMenu.set(player, own);
        if (foreignContainerOpen) {
            ChestMenu chest = mock(ChestMenu.class);
            chest.checkReachable = reachable; // a mock skips the field initializer
            player.containerMenu = chest;
        } else {
            player.containerMenu = own;
        }
        return player;
    }

    @Test
    void a_menu_a_plugin_opened_stays_open_across_a_change_of_vehicle() throws ReflectiveOperationException {
        // CraftHumanEntity#openInventory clears checkReachable: a plugin GUI (Typewriter, UiCore) is not tied to
        // a place, so riding cannot carry it away from its container, and closing it would break menus opened
        // around seats and cinematics.
        ServerPlayer player = playerWith(true, false);

        assertFalse(VehicleContainerGuard.rideChanged(player));
        verify(player, never()).closeContainer(any(InventoryCloseEvent.Reason.class));
    }

    @Test
    void a_player_who_changes_vehicle_with_a_chest_open_has_it_closed() throws ReflectiveOperationException {
        ServerPlayer player = playerWith(true);

        assertTrue(VehicleContainerGuard.rideChanged(player));
        verify(player).closeContainer(InventoryCloseEvent.Reason.CANT_USE);
    }

    @Test
    void a_player_with_only_its_own_inventory_is_left_alone() throws ReflectiveOperationException {
        ServerPlayer player = playerWith(false);

        assertFalse(VehicleContainerGuard.rideChanged(player));
        verify(player, never()).closeContainer(any(InventoryCloseEvent.Reason.class));
    }

    @Test
    void an_entity_that_is_not_a_player_is_left_alone() {
        assertFalse(VehicleContainerGuard.rideChanged(mock(Entity.class)));
    }

    @Test
    void the_vehicle_that_lets_a_player_out_closes_the_chest_the_player_kept_open() throws ReflectiveOperationException {
        // The real Entity#removePassenger, on a vehicle built without its constructor; no Bukkit event is
        // fired because the vehicle is not valid (not in a world), which leaves the removal itself.
        Entity vehicle = mock(Entity.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        doReturn(null).when(vehicle).getBukkitEntity();
        ServerPlayer player = playerWith(true);
        when(player.getBukkitEntity()).thenReturn(mock(CraftPlayer.class));
        vehicle.passengers = ImmutableList.of(player);
        Method removePassenger = Entity.class.getDeclaredMethod("removePassenger", Entity.class, boolean.class);
        removePassenger.setAccessible(true);

        assertTrue((Boolean) removePassenger.invoke(vehicle, player, false));

        assertTrue(vehicle.passengers.isEmpty());
        verify(player).closeContainer(InventoryCloseEvent.Reason.CANT_USE);
    }
}
