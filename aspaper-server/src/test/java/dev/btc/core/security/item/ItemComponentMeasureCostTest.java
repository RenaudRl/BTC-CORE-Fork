package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.component.CustomData;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 7.11 (MEDIUM): the work of measuring an item is counted (ItemComponentLimits.measurements, one per component measured),
 * not timed. With {@code enabled: false} nothing the server writes or reads from storage is measured; the key
 * {@code measure-on-network-encode} cuts the measure when an item is sent to a client and nothing else; the verdict of a
 * component that is over the limits is remembered, so it is not measured again at every send.
 */
@AllFeatures
class ItemComponentMeasureCostTest {

    private final ItemComponentLimits before = ItemComponentLimits.current();

    @AfterEach
    void restoreLimits() {
        ItemComponentLimits.configure(this.before);
    }

    @Test
    void with_enabled_false_nothing_the_server_writes_or_reads_from_storage_is_measured() {
        ItemComponentLimits.configure(ItemComponentLimits.UNBOUNDED);
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        DataComponentPatch input = ordinaryPatch();
        long start = ItemComponentLimits.measurements();

        Tag encoded = DataComponentPatch.CODEC.encodeStart(ops, input).getOrThrow();
        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, encoded).getOrThrow();
        DataComponentPatch sent = input.sanitizedForNetworkEncode(RegistryHelper.registryAccess());

        assertEquals(0L, ItemComponentLimits.measurements() - start, "no component is measured: persistent encode, persistent decode, network encode");
        assertEquals(7, decoded.get(DataComponentMap.EMPTY, DataComponents.REPAIR_COST));
        assertTrue(sent == input, "the patch that is sent is the patch itself");
    }

    @Test
    void with_enabled_false_what_a_client_sends_is_still_measured_so_the_fail_closed_decode_stays() {
        ItemComponentLimits.configure(ItemComponentLimits.UNBOUNDED);
        RegistryFriendlyByteBuf input = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            input.writeVarInt(2);
            input.writeVarInt(0);
            writeDelimited(input, DataComponents.MAX_STACK_SIZE, 500); // a VarInt on the wire, refused by the persistent codec (1 to 99)
            writeDelimited(input, DataComponents.REPAIR_COST, 7);
            long start = ItemComponentLimits.measurements();

            DataComponentPatch decoded = DataComponentPatch.DELIMITED_STREAM_CODEC.decode(input);

            assertTrue(ItemComponentLimits.measurements() - start > 0, "the network decode measures what a client sent");
            assertTrue(decoded.get(DataComponentMap.EMPTY, DataComponents.MAX_STACK_SIZE) == null, "a component that cannot be measured is removed");
            assertEquals(7, decoded.get(DataComponentMap.EMPTY, DataComponents.REPAIR_COST));
        } finally {
            input.release();
        }
    }

    @Test
    void by_default_an_item_is_measured_when_it_is_sent_and_when_it_is_stored() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        DataComponentPatch input = ordinaryPatch();
        long start = ItemComponentLimits.measurements();

        input.sanitizedForNetworkEncode(RegistryHelper.registryAccess());
        long afterSend = ItemComponentLimits.measurements();
        DataComponentPatch.CODEC.encodeStart(ops, input).getOrThrow();

        assertTrue(afterSend - start > 0, "measure-on-network-encode is true by default: it is the protection");
        assertTrue(ItemComponentLimits.measurements() - afterSend > 0);
    }

    @Test
    void measure_on_network_encode_false_cuts_the_measure_of_what_is_sent_and_nothing_else() {
        ItemComponentLimits.configure(new ItemComponentLimits(32, 16_384L, 65_536L, 262_144L, 65_536, 262_144, 262_144L, 4_194_304L, 1_048_576, true, false));
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        DataComponentPatch input = ordinaryPatch();
        long start = ItemComponentLimits.measurements();

        input.sanitizedForNetworkEncode(RegistryHelper.registryAccess());

        assertEquals(0L, ItemComponentLimits.measurements() - start, "an item sent to a client is not measured");

        long storing = ItemComponentLimits.measurements();
        Tag encoded = DataComponentPatch.CODEC.encodeStart(ops, input).getOrThrow();
        DataComponentPatch.CODEC.parse(ops, encoded).getOrThrow();

        assertTrue(ItemComponentLimits.measurements() - storing > 0, "what is stored is still measured");

        RegistryFriendlyByteBuf received = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            received.writeVarInt(1);
            received.writeVarInt(0);
            DataComponentType.STREAM_CODEC.encode(received, DataComponents.REPAIR_COST);
            DataComponents.REPAIR_COST.streamCodec().encode(received, 7);
            long reading = ItemComponentLimits.measurements();

            DataComponentPatch.STREAM_CODEC.decode(received);

            assertTrue(ItemComponentLimits.measurements() - reading > 0, "what a client sends is still measured");
        } finally {
            received.release();
        }
    }

    @Test
    void a_component_over_the_limits_is_measured_once_and_its_verdict_remembered_for_the_next_sends() {
        CustomData oversized = oversizedCustomData();
        DataComponentPatch input = DataComponentPatch.builder().set(DataComponents.CUSTOM_DATA, oversized).set(DataComponents.REPAIR_COST, 7).build();

        long start = ItemComponentLimits.measurements();
        DataComponentPatch first = input.sanitizedForNetworkEncode(RegistryHelper.registryAccess());
        long firstCost = ItemComponentLimits.measurements() - start;
        long secondStart = ItemComponentLimits.measurements();
        DataComponentPatch second = input.sanitizedForNetworkEncode(RegistryHelper.registryAccess());
        long secondCost = ItemComponentLimits.measurements() - secondStart;

        assertTrue(first.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_DATA) == null, "the oversized component is not sent");
        assertTrue(second.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_DATA) == null, "nor the second time");
        assertNotNull(second.get(DataComponentMap.EMPTY, DataComponents.REPAIR_COST), "the sibling stays");
        assertEquals(2L, firstCost, "the first send measures both components");
        assertEquals(1L, secondCost, "the second send measures the sibling only: the verdict on the oversized component is remembered");
    }

    @Test
    void a_verdict_is_not_reused_once_the_limits_changed() {
        CustomData oversized = oversizedCustomData();
        DataComponentPatch input = DataComponentPatch.builder().set(DataComponents.CUSTOM_DATA, oversized).build();
        input.sanitizedForNetworkEncode(RegistryHelper.registryAccess());

        ItemComponentLimits.configure(new ItemComponentLimits(32, 1_000_000L, 1_000_000L, 1_000_000L, 65_536, 262_144, 262_144L, 4_194_304L, 1_048_576));
        DataComponentPatch sent = input.sanitizedForNetworkEncode(RegistryHelper.registryAccess());

        assertNotNull(sent.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_DATA), "the new limits allow it, the old verdict does not apply");
    }

    private static DataComponentPatch ordinaryPatch() {
        CompoundTag tag = new CompoundTag();
        tag.putString("owner", "someone");
        return DataComponentPatch.builder().set(DataComponents.CUSTOM_DATA, CustomData.of(tag)).set(DataComponents.REPAIR_COST, 7).build();
    }

    private static CustomData oversizedCustomData() {
        ListTag list = new ListTag();
        for (int i = 0; i < 30_000; i++) {
            list.add(IntTag.valueOf(i));
        }
        CompoundTag tag = new CompoundTag();
        tag.put("list", list);
        return CustomData.of(tag);
    }

    private static <T> void writeDelimited(RegistryFriendlyByteBuf output, DataComponentType<T> type, T value) {
        DataComponentType.STREAM_CODEC.encode(output, type);
        RegistryFriendlyByteBuf component = new RegistryFriendlyByteBuf(Unpooled.buffer(), output);
        type.streamCodec().encode(component, value);
        output.writeVarInt(component.readableBytes());
        output.writeBytes(component);
        component.release();
    }
}
