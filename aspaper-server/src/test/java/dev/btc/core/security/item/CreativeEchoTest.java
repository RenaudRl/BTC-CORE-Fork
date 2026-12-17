package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import io.netty.buffer.Unpooled;
import io.papermc.paper.configuration.GlobalConfiguration;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.CraftRegistry;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.inventory.CraftInventoryView;
import org.bukkit.plugin.PluginManager;
import org.bukkit.support.DummyServerHelper;
import org.bukkit.support.RegistryHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * 7.12 Q1C (grand banc 17.4): the server sends a bundle of 256 000 nodes (769 KiB) whole, its bound going out is in nodes; a
 * creative client sends the slot back as it got it, and the bound coming in is in bytes (262 144), so the bundle came back
 * without its content and replaced the server's: 16 papers lost, nothing in quarantine. An item a client sends back without a
 * component it could not send never destroys the item of the server.
 */
class CreativeEchoTest {

    private static final int SLOT_A = 36;
    private static final int SLOT_B = 37;
    private static final int SLOT_C = 38;

    private final ItemComponentLimits before = ItemComponentLimits.current();

    @BeforeAll
    static void registriesAndServer() {
        // Paper's item obfuscation reads the registries once, before the feature environment would load Paper's configuration
        ClientWire.setUpRegistriesAndItemSanitizer();
        Bukkit.setServer(DummyServerHelper.setup());
        CraftRegistry.setMinecraftRegistry(RegistryHelper.registryAccess());
    }

    @BeforeEach
    void defaults() {
        ItemComponentLimits.configure(ItemComponentLimits.DEFAULTS);
    }

    @AfterEach
    void restore() {
        ItemComponentLimits.configure(this.before);
    }

    /** A paper whose custom_data is a list of {@code entries} strings of one character: about 3 bytes and 1 node each. */
    private static ItemStack paper(final String value, final int entries) {
        final ListTag list = new ListTag();
        for (int i = 0; i < entries; i++) {
            list.add(StringTag.valueOf(value));
        }
        final CompoundTag tag = new CompoundTag();
        tag.put("bulk", list);
        final ItemStack paper = new ItemStack(Items.PAPER);
        paper.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return paper;
    }

    /** The bundle of the bench: 16 papers of 16 000 entries, 256 000 nodes, under the carrier budget of 262 144 nodes. */
    private static ItemStack serverBundle(final String value) {
        final List<ItemStackTemplate> papers = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            papers.add(ItemStackTemplate.fromNonEmptyStack(paper(value, 16_000)));
        }
        final ItemStack bundle = new ItemStack(Items.BUNDLE);
        bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(papers));
        bundle.set(DataComponents.CUSTOM_NAME, Component.literal("Courrier"));
        return bundle;
    }

    /** The stack a client gets when the server sends {@code stack}: the bound going out is in nodes. */
    private static ItemStack sentToClient(final ItemStack stack) {
        final RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
            return ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        } finally {
            buf.release();
        }
    }

    @Test
    void the_bundle_of_the_bench_goes_out_whole_and_does_not_come_back_whole() {
        final ItemStack bundle = serverBundle("x");

        assertTrue(ItemStack.matches(bundle, sentToClient(bundle)), "under the bound going out (nodes): the client gets it whole");
        final int bytes = ClientWire.wireBytes(bundle);
        assertTrue(bytes > ItemComponentLimits.DEFAULTS.untrustedMaxCarrierBytes(), bytes + " bytes: over the bound coming in");
        final ItemStack back = ClientWire.receivedInCreative(bundle);
        assertTrue(back.get(DataComponents.BUNDLE_CONTENTS).isEmpty(), "what the client sends back has lost its content");
        assertTrue(back.wereComponentsSanitizedDuringDecode());
    }

    @Test
    void a_creative_client_sending_the_slot_back_as_it_got_it_does_not_lose_the_bundle() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativePlayer player = new CreativePlayer();
        player.slots.put(SLOT_A, bundle);

        player.sends(SLOT_A, ClientWire.receivedInCreative(sentToClient(bundle)));

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_A)), "the 16 papers of the server are lost: " + player.in(SLOT_A).get(DataComponents.BUNDLE_CONTENTS));
    }

    @Test
    void a_bundle_moved_by_a_creative_client_arrives_whole() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativePlayer player = new CreativePlayer();
        player.slots.put(SLOT_A, bundle);

        // the creative cursor is on the client: picking the bundle up empties A, putting it down sends it into B
        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));

        assertTrue(player.in(SLOT_A).isEmpty());
        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "the bundle arrives without its content: " + player.in(SLOT_B).get(DataComponents.BUNDLE_CONTENTS));
    }

    @Test
    void a_bundle_swapped_by_a_creative_client_with_a_stone_arrives_whole() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativePlayer player = new CreativePlayer();
        player.slots.put(SLOT_A, bundle);
        player.slots.put(SLOT_B, new ItemStack(Items.STONE, 3));

        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));
        player.sends(SLOT_A, new ItemStack(Items.STONE, 3));

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)));
        assertTrue(ItemStack.matches(new ItemStack(Items.STONE, 3), player.in(SLOT_A)));
    }

    @Test
    void a_moved_bundle_is_given_back_once_and_not_copied() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativePlayer player = new CreativePlayer();
        player.slots.put(SLOT_A, bundle);

        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(sentToClient(bundle)));
        player.sends(SLOT_C, ClientWire.receivedInCreative(sentToClient(bundle)));

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)));
        assertTrue(player.in(SLOT_C).get(DataComponents.BUNDLE_CONTENTS).isEmpty(), "a second copy of a carrier over the bound coming in");
    }

    // ---- what a client builds: the bound coming in is not relaxed --------------------------------------------------

    @Test
    void a_new_giant_bundle_does_not_replace_the_item_of_a_slot() throws ReflectiveOperationException {
        final CreativePlayer player = new CreativePlayer();
        player.slots.put(SLOT_B, new ItemStack(Items.STONE, 3));

        player.sends(SLOT_B, ClientWire.receivedInCreative(serverBundle("y")));

        assertTrue(ItemStack.matches(new ItemStack(Items.STONE, 3), player.in(SLOT_B)), "the stone of the server stays: " + player.in(SLOT_B));
    }

    @Test
    void a_new_giant_bundle_in_an_empty_slot_comes_without_its_content() throws ReflectiveOperationException {
        final CreativePlayer player = new CreativePlayer();

        player.sends(SLOT_B, ClientWire.receivedInCreative(serverBundle("y")));

        assertEquals(Items.BUNDLE, player.in(SLOT_B).getItem());
        assertTrue(player.in(SLOT_B).get(DataComponents.BUNDLE_CONTENTS).isEmpty());
    }

    @Test
    void a_giant_bundle_put_down_after_a_pick_up_is_the_one_of_the_server_and_not_the_one_of_the_client() throws ReflectiveOperationException {
        final ItemStack bundle = serverBundle("x");
        final CreativePlayer player = new CreativePlayer();
        player.slots.put(SLOT_A, bundle);

        player.sends(SLOT_A, ItemStack.EMPTY);
        player.sends(SLOT_B, ClientWire.receivedInCreative(serverBundle("y"))); // same name, other content of its own

        assertTrue(ItemStack.matches(bundle, player.in(SLOT_B)), "only the content the server had comes back");
        assertFalse(ItemStack.matches(serverBundle("y"), player.in(SLOT_B)));
    }

    /** A creative player whose slots hold what the handler of the packet puts in them. */
    private static final class CreativePlayer {

        final Map<Integer, ItemStack> slots = new HashMap<>();
        private final Map<Integer, Slot> slotMocks = new HashMap<>();
        private final ServerGamePacketListenerImpl listener;

        CreativePlayer() throws ReflectiveOperationException {
            this.listener = mock(ServerGamePacketListenerImpl.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
            final ServerPlayer player = mock(ServerPlayer.class);
            final ServerLevel level = mock(ServerLevel.class);
            final MinecraftServer server = mock(MinecraftServer.class);
            final PacketProcessor processor = mock(PacketProcessor.class);
            final InventoryMenu menu = mock(InventoryMenu.class);
            final CraftServer craftServer = mock(CraftServer.class);
            final PluginManager plugins = mock(PluginManager.class);

            when(processor.isSameThread()).thenReturn(true);
            when(server.packetProcessor()).thenReturn(processor);
            when(level.getServer()).thenReturn(server);
            when(level.enabledFeatures()).thenReturn(FeatureFlags.REGISTRY.allFlags());
            when(player.level()).thenReturn(level);
            when(player.hasInfiniteMaterials()).thenReturn(true);
            when(menu.getSlot(anyInt())).thenAnswer(call -> this.slot(call.getArgument(0)));
            when(menu.getBukkitView()).thenReturn(mock(CraftInventoryView.class));
            when(craftServer.getPluginManager()).thenReturn(plugins);
            set(Player.class, player, "inventoryMenu", menu);
            set(ServerPlayer.class, player, "connection", mock(ServerGamePacketListenerImpl.class));
            this.listener.player = player;
            set(findDeclaring(this.listener.getClass(), "cserver"), this.listener, "cserver", craftServer);
        }

        private Slot slot(final int index) {
            return this.slotMocks.computeIfAbsent(index, i -> {
                final Slot slot = mock(Slot.class);
                when(slot.getItem()).thenAnswer(call -> this.in(i));
                doAnswer(call -> this.slots.put(i, call.getArgument(0))).when(slot).setByPlayer(any(ItemStack.class));
                return slot;
            });
        }

        ItemStack in(final int index) {
            return this.slots.getOrDefault(index, ItemStack.EMPTY);
        }

        void sends(final int index, final ItemStack stack) {
            try (MockedStatic<GlobalConfiguration> configuration = mockStatic(GlobalConfiguration.class)) {
                final GlobalConfiguration paper = new GlobalConfiguration();
                paper.unsupportedSettings = paper.new UnsupportedSettings();
                configuration.when(GlobalConfiguration::get).thenReturn(paper);
                this.listener.handleSetCreativeModeSlot(new ServerboundSetCreativeModeSlotPacket((short) index, stack));
            }
        }

        private static Class<?> findDeclaring(final Class<?> type, final String field) {
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                try {
                    c.getDeclaredField(field);
                    return c;
                } catch (final NoSuchFieldException next) {
                    // look up
                }
            }
            throw new IllegalStateException(field);
        }

        private static void set(final Class<?> declaring, final Object target, final String name, final Object value) throws ReflectiveOperationException {
            final Field field = declaring.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        }
    }
}
