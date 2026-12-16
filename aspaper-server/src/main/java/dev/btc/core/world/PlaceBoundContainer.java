package dev.btc.core.world;

import net.minecraft.server.level.ServerPlayer;
import org.bukkit.event.inventory.InventoryCloseEvent;

/**
 * The one rule behind {@link VehicleContainerGuard} and {@link TeleportContainerGuard}: only a container tied to a
 * place (a chest, a furnace, a villager trade; {@code AbstractContainerMenu#checkReachable} is true) can be carried
 * away from its place, so only that one is closed when the player is moved. A menu a plugin opened has
 * {@code checkReachable} cleared by {@code CraftHumanEntity#openInventory}: Typewriter and UiCore menus, and the
 * cinematics that teleport or seat a player, keep their screen.
 */
final class PlaceBoundContainer {

    private PlaceBoundContainer() {
    }

    /** @return true when the container of the player was closed */
    static boolean closeIfAny(final ServerPlayer player, final InventoryCloseEvent.Reason reason) {
        if (player.containerMenu != player.inventoryMenu && player.containerMenu.checkReachable) {
            player.closeContainer(reason);
            return true;
        }
        return false;
    }
}
