package dev.btc.core.performance;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ca.spottedleaf.moonrise.patches.chunk_system.player.RegionizedPlayerChunkLoader;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import dev.btc.core.config.BTCCoreConfig;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Unit;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The ticket that keeps the chunk of a joining player is only added when {@code performance.join-chunk-ticket} is on. */
class JoinChunkTicketTest {

    private boolean savedEnabled;
    private int savedTicks;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void save() {
        savedEnabled = BTCCoreConfig.joinChunkTicketEnabled;
        savedTicks = BTCCoreConfig.joinChunkTicketTicks;
    }

    @AfterEach
    void restore() {
        BTCCoreConfig.joinChunkTicketEnabled = savedEnabled;
        BTCCoreConfig.joinChunkTicketTicks = savedTicks;
    }

    @Test
    void off_by_default_nothing_is_added() {
        ChunkHolderManager chunks = mock(ChunkHolderManager.class);

        JoinChunkTicket.onJoin(chunks, new ChunkPos(3, 4));

        verifyNoInteractions(chunks);
    }

    @Test
    void on_the_chunk_of_the_player_is_held_at_ticking_level() {
        BTCCoreConfig.joinChunkTicketEnabled = true;
        BTCCoreConfig.joinChunkTicketTicks = 40;
        ChunkHolderManager chunks = mock(ChunkHolderManager.class);
        ChunkPos position = new ChunkPos(3, 4);

        JoinChunkTicket.onJoin(chunks, position);

        verify(chunks).addTicketAtLevel(RegionizedPlayerChunkLoader.PLAYER_JOIN, position, RegionizedPlayerChunkLoader.TICK_TICKET_LEVEL, Unit.INSTANCE);
    }
}
