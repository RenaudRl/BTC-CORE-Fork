package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import java.lang.reflect.Field;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * 2.3.1, Paper #14584 (fix: Paper PR #14605). In 26.3 the client acknowledges the join teleport with its
 * position, and {@code handleAcceptTeleportPacket} runs the movement check on it at once. That check measures
 * the move from {@code firstGoodX/Y/Z}, which only the first {@code tickPlayer()} sets: an acknowledgement
 * handled before it measured the move from (0, 0, 0) and logged "moved too quickly!" with the join position
 * (reproduced on the bench: 2 joins out of 10 at (500.5, -60, 500.5)).
 *
 * <p>The listener is built without its constructor (as in {@code CommandNestingTest}). The player is made a
 * passenger so the movement handler takes its short branch: what is asserted is the anchor the speed check of
 * the long branch reads, {@code firstGood*}, right after the acknowledgement.
 */
@AllFeatures
class JoinTeleportAnchorTest {

    private static final double X = 500.5;
    private static final double Y = -60.0;
    private static final double Z = 500.5;

    private static ServerGamePacketListenerImpl listenerAwaiting(int teleportId, int tickCount) throws ReflectiveOperationException {
        ServerGamePacketListenerImpl listener = mock(ServerGamePacketListenerImpl.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        ServerPlayer player = mock(ServerPlayer.class);
        ServerLevel level = mock(ServerLevel.class, RETURNS_DEEP_STUBS);
        when(level.getServer().packetProcessor().isSameThread()).thenReturn(true);
        when(player.level()).thenReturn(level);
        // Where absSnapTo put the player: the confirmed join position.
        when(player.getX()).thenReturn(X);
        when(player.getY()).thenReturn(Y);
        when(player.getZ()).thenReturn(Z);
        when(player.isPassenger()).thenReturn(true);
        listener.player = player;
        set(listener, "awaitingTeleport", teleportId);
        set(listener, "awaitingPositionFromClient", new Vec3(X, Y, Z));
        set(listener, "tickCount", tickCount);
        return listener;
    }

    private static void set(ServerGamePacketListenerImpl listener, String name, Object value) throws ReflectiveOperationException {
        Field field = ServerGamePacketListenerImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(listener, value);
    }

    private static double get(ServerGamePacketListenerImpl listener, String name) throws ReflectiveOperationException {
        Field field = ServerGamePacketListenerImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getDouble(listener);
    }

    @Test
    void the_join_teleport_acknowledged_before_the_first_tick_is_measured_from_the_join_position() throws ReflectiveOperationException {
        ServerGamePacketListenerImpl listener = listenerAwaiting(7, 0);

        listener.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(7, X, Y, Z, 0.0F, 0.0F));

        assertEquals(X, get(listener, "firstGoodX"), "the speed check must measure from the join position, not from 0");
        assertEquals(Y, get(listener, "firstGoodY"));
        assertEquals(Z, get(listener, "firstGoodZ"));
    }

    @Test
    void after_the_first_tick_an_acknowledgement_leaves_the_anchor_of_the_tick() throws ReflectiveOperationException {
        // Same guard as handleMovePlayer: only tick 0 resets; later the tick's own anchor stands.
        ServerGamePacketListenerImpl listener = listenerAwaiting(8, 3);
        set(listener, "firstGoodX", 10.0);
        set(listener, "firstGoodY", 64.0);
        set(listener, "firstGoodZ", 10.0);

        listener.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(8, X, Y, Z, 0.0F, 0.0F));

        assertEquals(10.0, get(listener, "firstGoodX"));
        assertEquals(64.0, get(listener, "firstGoodY"));
        assertEquals(10.0, get(listener, "firstGoodZ"));
    }

    @Test
    void an_acknowledgement_of_another_teleport_changes_nothing() throws ReflectiveOperationException {
        ServerGamePacketListenerImpl listener = listenerAwaiting(9, 0);

        listener.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(4, X, Y, Z, 0.0F, 0.0F));

        assertEquals(0.0, get(listener, "firstGoodX"));
    }
}
