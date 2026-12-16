package dev.btc.core.world;

import net.minecraft.server.level.ServerPlayer;
import org.bukkit.event.inventory.InventoryCloseEvent;

/**
 * Checkup 10.5.2 (CraftCanvasMC/Canvas 91e21cec and 2949565d, GPL-3.0). Paper 26.3 closes nothing when a player is
 * teleported: {@code ServerPlayer#teleport} moves the player, and the menu is only revalidated by the next tick,
 * where {@code Container#stillValidBlockEntity} compares positions and not worlds, so a chest of one world stays
 * open in another at the same coordinates, and a nearby teleport keeps it open. The container tied to a place is
 * closed when the player is teleported; closing a villager trade runs {@code MerchantMenu#removed}, which ends
 * the trade ({@code setTradingPlayer(null)}, so {@code stopTrading()}) and gives the offered items back. A menu a
 * plugin opened stays open (see {@link PlaceBoundContainer}).
 *
 * <p>Called by {@code ServerPlayer#teleport} once the teleport event let the journey happen, on the thread that owns
 * the player. A world is never unloaded with a player in it ({@code CraftServer#unloadWorld}): the evacuation of a
 * Slime world teleports its players out first, and ends here.
 */
public final class TeleportContainerGuard {

    private TeleportContainerGuard() {
    }

    /**
     * @param player the player about to be moved
     * @return true when a container was closed
     */
    public static boolean teleporting(final ServerPlayer player) {
        return PlaceBoundContainer.closeIfAny(player, InventoryCloseEvent.Reason.TELEPORT);
    }
}
