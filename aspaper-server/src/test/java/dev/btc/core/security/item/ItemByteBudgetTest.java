package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.ItemLore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 7.12, HIGH: the budgets were per component (64 KiB) and for the carriers together (1 MiB), not per item. A creative client
 * could send an item of about 1 MiB of incompressible bytes, each component under its limit; six of them worn, the equipment
 * packet every viewer gets was over the frame of 2 MiB, and only the container content packet had a fallback for that: every
 * viewer was kicked. An item a client sends now weighs at most {@code untrusted-max-item-bytes}, and the equipment packet
 * falls back to one packet per slot.
 */
class ItemByteBudgetTest {

    private static java.lang.reflect.Field configInstance;
    private static Object previousConfig;

    @org.junit.jupiter.api.BeforeAll
    static void registries() throws ReflectiveOperationException {
        ClientWire.setUpRegistriesAndItemSanitizer();
        // Connection reads Paper's global configuration (the join budget) when its class is initialised, as a mock does.
        final io.papermc.paper.configuration.GlobalConfiguration global = new io.papermc.paper.configuration.GlobalConfiguration();
        global.misc = global.new Misc();
        global.packetLimiter = global.new PacketLimiter();
        configInstance = io.papermc.paper.configuration.GlobalConfiguration.class.getDeclaredField("instance");
        configInstance.setAccessible(true);
        previousConfig = configInstance.get(null);
        configInstance.set(null, global);
    }

    @org.junit.jupiter.api.AfterAll
    static void restorePaperConfig() throws ReflectiveOperationException {
        configInstance.set(null, previousConfig);
    }

    private final ItemComponentLimits before = ItemComponentLimits.current();

    @AfterEach
    void restoreLimits() {
        ItemComponentLimits.configure(this.before);
    }

    private static CustomData bytes(final int length, final int seed) {
        final byte[] noise = new byte[length];
        new java.util.Random(seed).nextBytes(noise);
        final CompoundTag tag = new CompoundTag();
        tag.putByteArray("blob", noise);
        return CustomData.of(tag);
    }

    /** About 1 MiB: 60 000 random bytes in custom_data, and a box of 16 sticks carrying as much each. */
    private static List<TypedDataComponent<?>> aboutOneMebibyte() {
        final List<ItemStack> boxed = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            final ItemStack stick = new ItemStack(Items.STICK);
            stick.set(DataComponents.CUSTOM_DATA, bytes(60_000, i + 1));
            boxed.add(stick);
        }
        return List.of(
            new TypedDataComponent<>(DataComponents.CUSTOM_DATA, bytes(60_000, 0)),
            new TypedDataComponent<>(DataComponents.CONTAINER, ItemContainerContents.fromItems(boxed)));
    }

    @Test
    void an_item_a_creative_client_sends_weighs_at_most_the_item_budget() {
        ItemComponentLimits.configure(ItemComponentLimits.DEFAULTS);

        final ItemStack received = ClientWire.receivedInCreative(Items.SHULKER_BOX, aboutOneMebibyte());

        final int weight = ClientWire.wireBytes(received);
        assertTrue(weight <= 262_144, "the item kept " + weight + " bytes"); // security.item-components.untrusted-max-item-bytes
        assertNotNull(received.get(DataComponents.CUSTOM_DATA), "what fits is kept");
        assertEquals(ItemContainerContents.EMPTY, received.get(DataComponents.CONTAINER), "the component that goes over the budget of the item is left out");
        assertTrue(received.wereComponentsSanitizedDuringDecode(), "the slot is sent back to the client");
    }

    @Test
    void a_rich_shulker_box_fits_the_item_budget() {
        ItemComponentLimits.configure(ItemComponentLimits.DEFAULTS);
        final List<ItemStack> swords = new ArrayList<>();
        for (int s = 0; s < 27; s++) {
            final ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
            final List<Component> lore = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                lore.add(Component.literal("Line " + i + " of the lore of a sword of the content of BTC"));
            }
            sword.set(DataComponents.LORE, new ItemLore(lore));
            final CompoundTag custom = new CompoundTag();
            for (int k = 0; k < 60; k++) {
                custom.putString("btc:key" + k, "value " + k);
            }
            sword.set(DataComponents.CUSTOM_DATA, CustomData.of(custom));
            swords.add(sword);
        }

        final ItemStack received = ClientWire.receivedInCreative(Items.SHULKER_BOX,
            List.of(new TypedDataComponent<>(DataComponents.CONTAINER, ItemContainerContents.fromItems(swords))));

        assertNotNull(received.get(DataComponents.CONTAINER));
        assertFalse(received.wereComponentsSanitizedDuringDecode());
    }

    @Test
    void an_equipment_packet_too_large_for_a_frame_is_sent_slot_by_slot() {
        final List<Pair<EquipmentSlot, ItemStack>> slots = List.of(
            Pair.of(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET)),
            Pair.of(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE)),
            Pair.of(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK)));
        final ClientboundSetEquipmentPacket packet = new ClientboundSetEquipmentPacket(42, slots);
        final Connection connection = mock(Connection.class);

        assertTrue(packet.hasLargePacketFallback(), "a too large equipment packet kicked every viewer");
        assertTrue(packet.packetTooLarge(connection));

        final List<ClientboundSetEquipmentPacket> sent = sentEquipment(connection);
        assertEquals(3, sent.size());
        for (int i = 0; i < 3; i++) {
            assertEquals(42, sent.get(i).getEntity());
            assertEquals(List.of(slots.get(i)), sent.get(i).getSlots());
        }
    }

    @Test
    void one_slot_still_too_large_is_sent_as_the_plain_item() {
        final ItemStack heavy = new ItemStack(Items.STICK, 3);
        heavy.set(DataComponents.CUSTOM_DATA, bytes(1_000, 9));
        final ClientboundSetEquipmentPacket packet = new ClientboundSetEquipmentPacket(7, List.of(Pair.of(EquipmentSlot.MAINHAND, heavy)));
        final Connection connection = mock(Connection.class);

        assertTrue(packet.packetTooLarge(connection));

        final List<ClientboundSetEquipmentPacket> sent = sentEquipment(connection);
        assertEquals(1, sent.size());
        final ItemStack shown = sent.getFirst().getSlots().getFirst().getSecond();
        assertEquals(Items.STICK, shown.getItem(), "the viewer still sees what is held");
        assertEquals(3, shown.getCount());
        assertTrue(shown.getComponentsPatch().isEmpty(), "without what made it too large");
        assertNotNull(heavy.get(DataComponents.CUSTOM_DATA), "the item itself is not touched");
    }

    private static List<ClientboundSetEquipmentPacket> sentEquipment(final Connection connection) {
        @SuppressWarnings("unchecked") final ArgumentCaptor<Packet<?>> captor = ArgumentCaptor.forClass(Packet.class);
        verify(connection, atLeastOnce()).send(captor.capture());
        final List<ClientboundSetEquipmentPacket> sent = new ArrayList<>();
        for (final Packet<?> each : captor.getAllValues()) {
            sent.add((ClientboundSetEquipmentPacket) each);
        }
        return sent;
    }
}
