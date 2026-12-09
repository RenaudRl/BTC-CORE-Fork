package dev.btc.core.performance;

import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import ca.spottedleaf.moonrise.patches.chunk_system.ticket.ChunkSystemTicketType;
import dev.btc.core.config.BTCCoreConfig;
import net.minecraft.util.Unit;
import net.minecraft.world.level.ChunkPos;

/**
 * Holds the chunk a player joins in for a few seconds, so that the chunk the entity add loads and then drops is
 * still there when the chunk loader of the player asks for it (PaperMC/Paper#11398, as carried by Leaf 0191,
 * GPL-3.0-only, Jason Penilla). Off unless {@code performance.join-chunk-ticket.enabled}.
 */
public final class JoinChunkTicket {

    private JoinChunkTicket() {
    }

    /** Called once the player joined the world, before it is added to it. */
    public static void onJoin(ChunkHolderManager chunks, ChunkPos position) {
        if (!BTCCoreConfig.joinChunkTicketEnabled) return;

        ((ChunkSystemTicketType) (Object) RegionizedPlayerChunkLoader.PLAYER_JOIN).moonrise$setTimeout(BTCCoreConfig.joinChunkTicketTicks);
        chunks.addTicketAtLevel(RegionizedPlayerChunkLoader.PLAYER_JOIN, position, RegionizedPlayerChunkLoader.TICK_TICKET_LEVEL, Unit.INSTANCE);
    }
}
