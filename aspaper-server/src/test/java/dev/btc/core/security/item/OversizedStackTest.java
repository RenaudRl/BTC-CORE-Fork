package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import io.papermc.paper.configuration.GlobalConfiguration;
import java.lang.reflect.Field;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.component.ItemContainerContents;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.inventory.CraftInventoryView;
import org.bukkit.plugin.PluginManager;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * Scissors-ASP a5bea5fdcc (7.1): a stack above the maximum of its item is brought back to the maximum, not deleted.
 * In the creative inventory a client can send 64 swords (a saved toolbar, an edited item), and shulker boxes, bundles
 * and crossbows hold such entries: the server ignored the first and turned the second into nothing when the stack was
 * read, so the player lost the item that was valid but for its count.
 */
@AllFeatures
class OversizedStackTest {

    // ---- creative inventory: the handler of the packet --------------------------------------------------------

    private static final short HOTBAR_SLOT = 36;

    /** The stack the handler puts in the slot of the player when a creative client sends {@code sent}; null: no stack was put. */
    private static ItemStack stackPutInSlotBy(ItemStack sent) throws ReflectiveOperationException {
        return stackPutInSlotBy(sent, mock(ServerGamePacketListenerImpl.class));
    }

    /** {@code connection} is the listener the handler sends its packets with: the one of the mocked player. */
    private static ItemStack stackPutInSlotBy(ItemStack sent, ServerGamePacketListenerImpl connection) throws ReflectiveOperationException {
        ServerGamePacketListenerImpl listener = mock(ServerGamePacketListenerImpl.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        ServerPlayer player = mock(ServerPlayer.class);
        ServerLevel level = mock(ServerLevel.class);
        MinecraftServer server = mock(MinecraftServer.class);
        PacketProcessor processor = mock(PacketProcessor.class);
        InventoryMenu menu = mock(InventoryMenu.class);
        Slot slot = mock(Slot.class);
        CraftInventoryView view = mock(CraftInventoryView.class);
        CraftServer craftServer = mock(CraftServer.class);
        PluginManager plugins = mock(PluginManager.class);

        when(processor.isSameThread()).thenReturn(true);
        when(server.packetProcessor()).thenReturn(processor);
        when(level.getServer()).thenReturn(server);
        when(level.enabledFeatures()).thenReturn(FeatureFlags.REGISTRY.allFlags());
        when(player.level()).thenReturn(level);
        when(player.hasInfiniteMaterials()).thenReturn(true);
        when(menu.getSlot(HOTBAR_SLOT)).thenReturn(slot);
        when(slot.getItem()).thenReturn(ItemStack.EMPTY);
        when(menu.getBukkitView()).thenReturn(view);
        when(craftServer.getPluginManager()).thenReturn(plugins);
        set(Player.class, player, "inventoryMenu", menu);
        set(ServerPlayer.class, player, "connection", connection);
        listener.player = player;
        set(findDeclaring(listener.getClass(), "cserver"), listener, "cserver", craftServer);

        try (MockedStatic<GlobalConfiguration> configuration = mockStatic(GlobalConfiguration.class)) {
            GlobalConfiguration paper = new GlobalConfiguration();
            paper.unsupportedSettings = paper.new UnsupportedSettings(); // 7.11: the handler reads it before it resends the slot
            configuration.when(GlobalConfiguration::get).thenReturn(paper);
            listener.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket(HOTBAR_SLOT, sent));
        } catch (NullPointerException afterTheSlotWasSet) {
            // The Paper settings after the slot is set are not what is under test.
        }

        ArgumentCaptor<ItemStack> put = ArgumentCaptor.forClass(ItemStack.class);
        try {
            verify(slot).setByPlayer(put.capture());
        } catch (AssertionError neverSet) {
            verify(slot, never()).setByPlayer(any());
            return null;
        }
        return put.getValue();
    }

    private static Class<?> findDeclaring(Class<?> type, String field) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                c.getDeclaredField(field);
                return c;
            } catch (NoSuchFieldException next) {
                // look up
            }
        }
        throw new IllegalStateException(field);
    }

    private static void set(Class<?> declaring, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = declaring.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void sixty_four_swords_from_the_creative_inventory_are_one_sword_and_not_nothing() throws ReflectiveOperationException {
        ItemStack swords = new ItemStack(Items.DIAMOND_SWORD, 64);
        swords.set(DataComponents.CUSTOM_NAME, Component.literal("Excalibur"));

        ItemStack put = stackPutInSlotBy(swords);

        assertTrue(put != null, "the item must not be dropped");
        assertEquals(Items.DIAMOND_SWORD, put.getItem());
        assertEquals(1, put.getCount());
        assertEquals(Component.literal("Excalibur"), put.get(DataComponents.CUSTOM_NAME));
    }

    @Test
    void a_stack_above_the_maximum_of_a_stackable_item_is_brought_back_to_the_maximum() throws ReflectiveOperationException {
        ItemStack put = stackPutInSlotBy(new ItemStack(Items.COBBLESTONE, 99));

        assertTrue(put != null, "the item must not be dropped");
        assertEquals(64, put.getCount());
    }

    /** 7.11: the client applied its own 64 swords; the server holds one, so the slot goes back to the client. */
    @Test
    void a_creative_stack_brought_back_to_the_maximum_is_sent_back_to_the_client() throws ReflectiveOperationException {
        ServerGamePacketListenerImpl connection = mock(ServerGamePacketListenerImpl.class);

        stackPutInSlotBy(new ItemStack(Items.DIAMOND_SWORD, 64), connection);

        verify(connection).send(any(net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket.class));
    }

    @Test
    void a_creative_stack_that_was_right_is_not_sent_back() throws ReflectiveOperationException {
        ServerGamePacketListenerImpl connection = mock(ServerGamePacketListenerImpl.class);

        stackPutInSlotBy(new ItemStack(Items.COBBLESTONE, 40), connection);

        verify(connection, never()).send(any(net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket.class));
    }

    @Test
    void a_stack_that_was_right_is_put_in_the_slot_as_it_was() throws ReflectiveOperationException {
        ItemStack stack = new ItemStack(Items.COBBLESTONE, 40);

        ItemStack put = stackPutInSlotBy(stack);

        assertTrue(put != null);
        assertEquals(40, put.getCount());
    }

    /** A count above 99 is not an oversized stack but a malformed packet: the codec refuses it, as in vanilla. */
    @Test
    void a_count_of_127_is_refused_by_the_codec_and_is_not_clamped() {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            buffer.writeShort(HOTBAR_SLOT);
            buffer.writeVarInt(127);
            Item.STREAM_CODEC.encode(buffer, Items.COBBLESTONE.builtInRegistryHolder());
            buffer.writeVarInt(0);
            buffer.writeVarInt(0);

            assertThrows(DecoderException.class, () -> ServerboundSetCreativeModeSlotPacket.STREAM_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    // ---- what is read from storage: entries of shulker boxes, bundles and crossbows --------------------------------

    private static ItemStack throughStorage(ItemStack stack) {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        Tag saved = ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        return ItemStack.CODEC.parse(ops, saved).getOrThrow();
    }

    @Test
    void a_shulker_box_holding_sixty_four_swords_keeps_a_sword_when_it_is_read() {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND_SWORD, 64), new ItemStack(Items.COBBLESTONE, 10))));

        ItemStack loaded = throughStorage(shulker);

        List<ItemStack> held = loaded.get(DataComponents.CONTAINER).nonEmptyItemCopyStream().toList();
        assertEquals(2, held.size(), "the swords must not be deleted");
        assertEquals(Items.DIAMOND_SWORD, held.get(0).getItem());
        assertEquals(1, held.get(0).getCount());
        assertEquals(10, held.get(1).getCount());
    }

    @Test
    void a_bundle_and_a_crossbow_holding_oversized_entries_keep_them_clamped() {
        ItemStackTemplate swords = new ItemStackTemplate(Items.DIAMOND_SWORD, 64);
        ItemStack bundle = new ItemStack(Items.BUNDLE);
        bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(swords)));
        ItemStack crossbow = new ItemStack(Items.CROSSBOW);
        crossbow.set(DataComponents.CHARGED_PROJECTILES, new ChargedProjectiles(List.of(swords)));

        assertEquals(List.of(new ItemStackTemplate(Items.DIAMOND_SWORD, 1)), throughStorage(bundle).get(DataComponents.BUNDLE_CONTENTS).items());
        assertEquals(List.of(new ItemStackTemplate(Items.DIAMOND_SWORD, 1)), throughStorage(crossbow).get(DataComponents.CHARGED_PROJECTILES).items());
    }

    @Test
    void a_shulker_box_inside_a_shulker_box_is_clamped_too() {
        ItemStack inner = new ItemStack(Items.SHULKER_BOX);
        inner.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND_SWORD, 64))));
        ItemStack outer = new ItemStack(Items.SHULKER_BOX);
        outer.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(inner)));

        ItemStack loaded = throughStorage(outer);

        ItemStack loadedInner = loaded.get(DataComponents.CONTAINER).nonEmptyItemCopyStream().findFirst().orElseThrow();
        assertEquals(1, loadedInner.get(DataComponents.CONTAINER).nonEmptyItemCopyStream().findFirst().orElseThrow().getCount());
    }

    @Test
    void a_stack_with_nothing_above_the_maximum_is_the_same_instance() {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.COBBLESTONE, 64))));

        assertSame(shulker, ItemStack.sanitizeNestedItems(shulker));
    }
}
