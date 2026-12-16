package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.ReloadableServerRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerInteractEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * A PlayerInteractEvent handler may deny the interaction with the clicked block and still allow the held item
 * (setUseInteractedBlock(DENY), setUseItemInHand(ALLOW)): the item must then do what it does on a block, a
 * block placed for a block item, while the block itself (here a chest) stays shut. Before the fix the server
 * returned right after the denial and the item never got used (PaperMC/Paper#13707; Szybks/AdvancedSlimePaper-Fixes
 * 7c590058, after PaperMC/Paper#13782).
 */
class DeniedBlockAllowedItemTest {

    private static final BlockPos CHEST_POS = new BlockPos(1, 64, 1);

    private ServerLevel level;
    private ServerPlayer player;
    private BlockState chest;
    private ServerPlayerGameMode mode;
    private Item item;
    private ItemStack stack;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void clickAChestWithAStick() {
        useAs(spy(Items.STICK)); // the registries are frozen: a spy of a registered item stands in for a new one
        // useOn is the point where a block item places its block; it is recorded and answers PASS
        doReturn(InteractionResult.PASS).when(item).useOn(any());
    }

    @Test
    void a_denied_block_with_an_allowed_item_uses_the_item_and_leaves_the_chest_shut() {
        InteractionResult result = click(Event.Result.DENY, Event.Result.ALLOW);

        verify(item).useOn(any());
        verify(chest, never()).useItemOn(any(), any(), any(), any(), any());
        verify(chest, never()).useWithoutItem(any(), any(), any());
        assertSame(InteractionResult.PASS, result);
    }

    @Test
    void a_denied_block_with_a_denied_item_does_nothing() {
        InteractionResult result = click(Event.Result.DENY, Event.Result.DENY);

        verify(item, never()).useOn(any());
        verify(chest, never()).useItemOn(any(), any(), any(), any(), any());
        verify(chest, never()).useWithoutItem(any(), any(), any());
        assertSame(InteractionResult.SUCCESS, result);
    }

    @Test
    void an_allowed_block_with_an_allowed_item_opens_the_chest() {
        InteractionResult result = click(Event.Result.ALLOW, Event.Result.ALLOW);

        verify(chest).useWithoutItem(any(), any(), any());
        verify(item, never()).useOn(any());
        assertSame(InteractionResult.SUCCESS, result);
    }

    @Test
    void a_denied_block_with_an_allowed_empty_bucket_leaves_the_chest_alone() {
        useAs(Items.BUCKET);

        InteractionResult result = click(Event.Result.DENY, Event.Result.ALLOW);

        verify(chest, never()).useItemOn(any(), any(), any(), any(), any());
        verify(chest, never()).useWithoutItem(any(), any(), any());
        assertSame(InteractionResult.PASS, result);
    }

    @Test
    void a_spectator_whose_block_interaction_is_denied_gets_pass_and_opens_nothing() throws ReflectiveOperationException {
        Field gameMode = ServerPlayerGameMode.class.getDeclaredField("gameModeForPlayer");
        gameMode.setAccessible(true);
        gameMode.set(mode, GameType.SPECTATOR);
        MenuProvider menu = mock(MenuProvider.class);
        when(chest.getMenuProvider(any(), any())).thenReturn(menu);

        InteractionResult result = click(Event.Result.DENY, Event.Result.ALLOW);

        verify(player, never()).openMenu(any());
        verify(item, never()).useOn(any());
        assertSame(InteractionResult.PASS, result);
    }

    // --- plumbing -------------------------------------------------------------------------------------

    /** Rebuilds the rig around the held item: the chest, the level, the player and a game mode in survival. */
    private void useAs(Item held) {
        item = held;
        stack = new ItemStack(Holder.direct(held));
        level = mock(ServerLevel.class);
        level.capturedBlockStates = new java.util.LinkedHashMap<>();
        level.capturedBlockEntities = new java.util.LinkedHashMap<>();
        when(level.enabledFeatures()).thenReturn(FeatureFlags.VANILLA_SET);
        // opening a block fires the DEFAULT_BLOCK_USE trigger, which builds a loot context from the level
        MinecraftServer server = mock(MinecraftServer.class);
        ReloadableServerRegistries.Holder registries = mock(ReloadableServerRegistries.Holder.class);
        when(server.reloadableRegistries()).thenReturn(registries);
        when(level.getServer()).thenReturn(server);
        when(level.getRandom()).thenReturn(RandomSource.create());
        chest = mock(BlockState.class);
        when(chest.getBlock()).thenReturn(Blocks.CHEST);
        when(chest.useItemOn(any(), any(), any(), any(), any())).thenReturn(InteractionResult.TRY_WITH_EMPTY_HAND);
        when(chest.useWithoutItem(any(), any(), any())).thenReturn(InteractionResult.SUCCESS);
        when(level.getBlockState(CHEST_POS)).thenReturn(chest);
        player = mock(ServerPlayer.class);
        when(player.level()).thenReturn(level);
        when(player.getCooldowns()).thenReturn(mock(ItemCooldowns.class));
        when(player.getAdvancements()).thenReturn(mock(PlayerAdvancements.class));
        when(player.getAbilities()).thenReturn(new Abilities());
        when(player.getItemInHand(InteractionHand.MAIN_HAND)).thenReturn(stack);
        when(player.getMainHandItem()).thenReturn(stack);
        when(player.getOffhandItem()).thenReturn(ItemStack.EMPTY);
        player.containerMenu = mock(AbstractContainerMenu.class);
        mode = new ServerPlayerGameMode(player);
    }

    /** The right click on the chest, with a PlayerInteractEvent handler that answers the two given results. */
    private InteractionResult click(Event.Result onBlock, Event.Result onItem) {
        PlayerInteractEvent event = mock(PlayerInteractEvent.class);
        when(event.useInteractedBlock()).thenReturn(onBlock);
        when(event.useItemInHand()).thenReturn(onItem);
        BlockHitResult hit = new BlockHitResult(Vec3.ZERO, Direction.UP, CHEST_POS, false);
        try (MockedStatic<CraftEventFactory> events = mockStatic(CraftEventFactory.class)) {
            events.when(() -> CraftEventFactory.callPlayerInteractEvent(any(), any(), any(), any(), any(), any(boolean.class), any(boolean.class), any(), any())).thenReturn(event);
            return mode.useItemOn(player, level, stack, InteractionHand.MAIN_HAND, hit);
        }
    }
}
