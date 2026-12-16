package io.papermc.paper.redstone;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * The EIGENCRAFT accelerator keeps no node for a redstone wire directly above the wire it expands, so reading the
 * block above (calculateCurrentChanges) must tolerate it. Such a wire is built with /setblock or WorldEdit, a
 * wire that sits on another wire (PaperMC/Paper#14565).
 *
 * <pre>
 *   y=65:  B  .
 *   y=64:  A  D      stone under A and D (y=63); B floats on A
 * </pre>
 *
 * B is powered and starts the walk, D is powered by a neighbour of its own, so the walk reaches A from D while B
 * is still cached as a wire above A.
 */
class RedstoneWireTurboStackedWiresTest {

    private static final BlockPos A = new BlockPos(0, 64, 0);
    private static final BlockPos D = new BlockPos(1, 64, 0);
    private static final BlockPos B = new BlockPos(0, 65, 0);

    private final Map<BlockPos, BlockState> blocks = new HashMap<>();
    private ServerLevel level;
    private RedstoneWireTurbo turbo;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void aFlatWorldWithTwoWiresOnStone() {
        this.blocks.put(new BlockPos(0, 63, 0), Blocks.STONE.defaultBlockState());
        this.blocks.put(new BlockPos(1, 63, 0), Blocks.STONE.defaultBlockState());
        this.blocks.put(A, Blocks.REDSTONE_WIRE.defaultBlockState());
        this.blocks.put(D, Blocks.REDSTONE_WIRE.defaultBlockState());
        this.level = mock(ServerLevel.class);
        when(this.level.getBlockState(any())).thenAnswer(call -> this.blocks.getOrDefault(call.<BlockPos>getArgument(0), Blocks.AIR.defaultBlockState()));
        this.turbo = new RedstoneWireTurbo((RedstoneWireBlock) Blocks.REDSTONE_WIRE);
    }

    /** A power source at the given position: what getBestNeighborSignal answers for it. */
    private void powered(final BlockPos... positions) {
        for (final BlockPos pos : positions) {
            when(this.level.getBestNeighborSignal(pos)).thenReturn(15);
        }
    }

    private void walkFrom(final BlockPos start) {
        try (MockedStatic<CraftEventFactory> events = mockStatic(CraftEventFactory.class)) {
            events.when(() -> CraftEventFactory.callRedstoneChange(any(), any(), anyInt(), anyInt()))
                .thenAnswer(call -> new BlockRedstoneEvent(null, call.getArgument(2), call.getArgument(3)));
            this.turbo.updateSurroundingRedstone(this.level, start, this.blocks.get(start), null);
        }
    }

    private BlockState powerOf(final int power) {
        return Blocks.REDSTONE_WIRE.defaultBlockState().setValue(RedstoneWireBlock.POWER, power);
    }

    @Test
    void a_wire_above_the_wire_being_computed_does_not_break_the_walk() {
        this.blocks.put(B, Blocks.REDSTONE_WIRE.defaultBlockState());
        this.powered(B, D);

        assertDoesNotThrow(() -> this.walkFrom(B));

        // the walk went on to A (power 15 at D, so 14 at A): the wire above did not stop the update
        verify(this.level).setBlock(eq(A), argThat(state -> state.getValue(RedstoneWireBlock.POWER) == 14), anyInt());
    }

    @Test
    void without_a_wire_above_the_walk_updates_the_neighbour_wire() {
        this.powered(D);

        assertDoesNotThrow(() -> this.walkFrom(D));

        verify(this.level).setBlock(eq(A), argThat(state -> state.getValue(RedstoneWireBlock.POWER) == 14), anyInt());
    }
}
