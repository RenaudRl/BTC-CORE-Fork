package dev.btc.core.world;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.bukkit.event.inventory.InventoryCloseEvent;

/**
 * Checkup 2.3.7 ("Ikea" dupe, after xymb's MultiPaper patch 0274, GPL-3.0). A container a player opened
 * stayed open, and its clicks were still applied, after the player got into or out of a vehicle (boat,
 * donkey...). A client cannot ride while a screen is open: only a modified client, or a plugin that moves a
 * player into a seat, gets there, and the vehicle then carries the open container along. The container is
 * closed when the riding state of a player changes, as vanilla closes it when it can no longer be used.
 * A menu a plugin opened ({@code checkReachable} cleared by {@code CraftHumanEntity#openInventory}) is not
 * tied to a place and stays open: Typewriter and UiCore menus around seats and cinematics keep working.
 *
 * <p>Called by {@code Entity#startRiding} and {@code Entity#removePassenger} once the change is made, on the
 * thread that owns the rider.
 */
public final class VehicleContainerGuard {

    private VehicleContainerGuard() {
    }

    /**
     * @param rider the entity that just got into or out of a vehicle
     * @return true when a container was closed
     */
    public static boolean rideChanged(final Entity rider) {
        if (rider instanceof ServerPlayer player
            && player.containerMenu != player.inventoryMenu
            && player.containerMenu.checkReachable) {
            player.closeContainer(InventoryCloseEvent.Reason.CANT_USE);
            return true;
        }
        return false;
    }
}
