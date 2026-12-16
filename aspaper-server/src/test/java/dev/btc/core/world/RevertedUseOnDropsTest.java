package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.core.Holder;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.block.CraftBlockState;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.event.block.BlockPlaceEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * Drops thrown while an item is used on a block belong to the block change the use makes: when a
 * protection plugin cancels the BlockPlaceEvent the block snapshots are put back, and the drops (the
 * hanging roots of a hoed rooted dirt, the contents of a chest an end portal swallows) must go with them,
 * or the player keeps both the block and its drops. Since Paper 26.3 build 277 the fix is Paper's own
 * (eaf2b8ecb2, "Don't leak drops of reverted block changes", PaperMC/Paper#14432); BTC patch 0037, which
 * carried the same change, was dropped, and this test now guards the upstream code.
 */
class RevertedUseOnDropsTest {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void drops_of_a_use_whose_block_placement_is_cancelled_never_reach_the_world() {
        ServerLevel level = level();
        ItemEntity drop = mock(ItemEntity.class);
        ItemStack stack = stackThatChangesABlockAndDrops(level, drop, InteractionResult.SUCCESS);

        try (MockedStatic<CraftEventFactory> events = mockStatic(CraftEventFactory.class)) {
            BlockPlaceEvent cancelled = mock(BlockPlaceEvent.class);
            when(cancelled.isCancelled()).thenReturn(true);
            events.when(() -> CraftEventFactory.callBlockPlaceEvent(any(), any(), any(), any(), any())).thenReturn(cancelled);

            InteractionResult result = stack.useOn(contextOf(level, stack));

            assertSame(InteractionResult.FAIL, result);
        }

        verify(level, never()).addFreshEntity(any());
    }

    @Test
    void drops_of_a_use_that_changes_no_block_still_reach_the_world() {
        ServerLevel level = level();
        ItemEntity drop = mock(ItemEntity.class);
        ItemStack stack = stackThatChangesABlockAndDrops(level, drop, InteractionResult.PASS);

        stack.useOn(contextOf(level, stack));

        verify(level).addFreshEntity(drop);
    }

    // --- plumbing -------------------------------------------------------------------------------------

    /** A level whose capture maps exist (a mock skips the field initializers). */
    private static ServerLevel level() {
        ServerLevel level = mock(ServerLevel.class);
        level.capturedBlockStates = new java.util.LinkedHashMap<>();
        level.capturedBlockEntities = new java.util.LinkedHashMap<>();
        return level;
    }

    /**
     * An item that, when used, records one block snapshot and throws one drop the way Block.popResource does:
     * into level.captureDrops when a capture is open, into the world otherwise.
     */
    private static ItemStack stackThatChangesABlockAndDrops(ServerLevel level, ItemEntity drop, InteractionResult outcome) {
        Item item = spy(Items.STICK); // the registries are frozen: a spy of a registered item stands in for a new one
        doAnswer(call -> {
            if (outcome == InteractionResult.SUCCESS) {
                level.capturedBlockStates.put(BlockPos.ZERO, mock(CraftBlockState.class));
            }
            if (level.captureDrops != null) {
                level.captureDrops.add(drop);
            } else {
                level.addFreshEntity(drop);
            }
            return outcome;
        }).when(item).useOn(any());
        return new ItemStack(Holder.direct(item));
    }

    private static UseOnContext contextOf(ServerLevel level, ItemStack stack) {
        Player player = mock(Player.class);
        when(player.getAbilities()).thenReturn(new Abilities());
        player.containerMenu = mock(AbstractContainerMenu.class);
        return new UseOnContext(level, player, InteractionHand.MAIN_HAND, stack, new BlockHitResult(Vec3.ZERO, Direction.UP, BlockPos.ZERO, false));
    }
}
