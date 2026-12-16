package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.stream.IntStream;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.component.CustomData;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * 7.11 (HIGH): a primitive array (byte[], int[], long[]) counted one node per element, so a custom_data over 16 384 bytes
 * (the PDC of a plugin, a serialized backpack inventory) lost its whole component, silently, at the save and at the load.
 * An array is counted by slices; its size is left to the byte limits (untrusted-max-bytes for a client).
 */
@AllFeatures
class PrimitiveArrayBudgetTest {

    /** 64 KiB: four times the node budget of a component when each element counts a node. */
    private static final int SIXTY_FOUR_KIB = 64 * 1024;

    @Test
    void a_64_kib_byte_array_in_custom_data_is_kept_by_the_persistent_encode() {
        byte[] payload = payload(SIXTY_FOUR_KIB);
        DataComponentPatch input = DataComponentPatch.builder().set(DataComponents.CUSTOM_DATA, customData("backpack", new ByteArrayTag(payload))).build();
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        CompoundTag encoded = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, input).getOrThrow();

        assertTrue(encoded.get("minecraft:custom_data") != null, "the component must reach the written tag");
        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, encoded).getOrThrow();
        assertArrayEquals(payload, byteArrayOf(decoded, "backpack"));
    }

    @Test
    void a_64_kib_byte_array_in_custom_data_is_kept_by_the_persistent_decode() {
        byte[] payload = payload(SIXTY_FOUR_KIB);
        CompoundTag components = new CompoundTag();
        components.put("minecraft:custom_data", customData("backpack", new ByteArrayTag(payload)).copyTag());
        components.putInt("minecraft:repair_cost", 7);
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, components).getOrThrow();

        assertArrayEquals(payload, byteArrayOf(decoded, "backpack"));
        assertEquals(7, decoded.get(DataComponentMap.EMPTY, DataComponents.REPAIR_COST));
    }

    @Test
    void a_64_kib_byte_array_is_kept_by_the_network_decode_and_encode() {
        byte[] payload = payload(SIXTY_FOUR_KIB);
        CustomData data = customData("backpack", new ByteArrayTag(payload));
        DataComponentPatch input = DataComponentPatch.builder().set(DataComponents.CUSTOM_DATA, data).build();

        // The encode: what the codec writes is this patch sanitized (the rest of the encoder needs a running server for the Paper obfuscation session).
        DataComponentPatch written = input.sanitizedForNetworkEncode(RegistryHelper.registryAccess());
        assertArrayEquals(payload, byteArrayOf(written, "backpack"));

        // The decode, on the wire format of the codec (counts, then type and value of each component).
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            buffer.writeVarInt(1);
            buffer.writeVarInt(0);
            DataComponentType.STREAM_CODEC.encode(buffer, DataComponents.CUSTOM_DATA);
            DataComponents.CUSTOM_DATA.streamCodec().encode(buffer, data);
            assertTrue(buffer.readableBytes() > SIXTY_FOUR_KIB, "the array is on the wire");

            DataComponentPatch decoded = DataComponentPatch.STREAM_CODEC.decode(buffer);

            assertArrayEquals(payload, byteArrayOf(decoded, "backpack"));
            assertTrue(!decoded.wasSanitizedDuringDecode(), "nothing was stripped, so the creative handler must not resend the slot");
        } finally {
            buffer.release();
        }
    }

    @Test
    void a_client_byte_array_under_the_byte_limit_of_a_component_is_kept_and_the_byte_limit_still_cuts_above_it() {
        RegistryFriendlyByteBuf input = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            int limit = ItemComponentLimits.current().untrustedMaxBytes();
            input.writeVarInt(2);
            input.writeVarInt(0);
            writeDelimited(input, DataComponents.CUSTOM_DATA, customData("fits", new ByteArrayTag(payload(limit / 2))));
            writeDelimited(input, DataComponents.REPAIR_COST, 7);

            DataComponentPatch decoded = DataComponentPatch.DELIMITED_STREAM_CODEC.decode(input);

            assertArrayEquals(payload(limit / 2), byteArrayOf(decoded, "fits"));
            assertTrue(!decoded.wasSanitizedDuringDecode());
        } finally {
            input.release();
        }

        input = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            int limit = ItemComponentLimits.current().untrustedMaxBytes();
            input.writeVarInt(1);
            input.writeVarInt(0);
            writeDelimited(input, DataComponents.CUSTOM_DATA, customData("too_big", new ByteArrayTag(payload(limit + 4096))));

            DataComponentPatch decoded = DataComponentPatch.DELIMITED_STREAM_CODEC.decode(input);

            assertTrue(decoded.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_DATA) == null, "the byte limit of a client still applies");
            assertTrue(decoded.wasSanitizedDuringDecode());
        } finally {
            input.release();
        }
    }

    @Test
    void int_and_long_arrays_are_counted_by_slices_too() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag data = new CompoundTag();
        data.put("ints", new IntArrayTag(IntStream.range(0, 40_000).toArray()));
        data.put("longs", new LongArrayTag(new long[40_000]));
        CompoundTag components = new CompoundTag();
        components.put("minecraft:custom_data", data);

        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, components).getOrThrow();

        assertNotNull(decoded.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_DATA), "an int[] and a long[] of 40 000 elements are not 80 000 nodes");
    }

    @Test
    void a_list_with_an_element_per_node_is_still_bounded() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ListTag list = new ListTag();
        for (int i = 0; i < 30_000; i++) {
            list.add(IntTag.valueOf(i));
        }
        CompoundTag data = new CompoundTag();
        data.put("attacker_chosen_list", list);
        CompoundTag components = new CompoundTag();
        components.put("minecraft:custom_data", data);

        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, components).getOrThrow();

        assertTrue(decoded.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_DATA) == null, "a list of 30 000 values is 30 000 nodes and over the budget of a component");
    }

    private static byte[] payload(int size) {
        byte[] bytes = new byte[size];
        for (int i = 0; i < size; i++) {
            bytes[i] = (byte) (i * 31 + 7);
        }
        return bytes;
    }

    private static CustomData customData(String key, Tag value) {
        CompoundTag tag = new CompoundTag();
        tag.put(key, value);
        return CustomData.of(tag);
    }

    private static byte[] byteArrayOf(DataComponentPatch patch, String key) {
        CustomData data = patch.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_DATA);
        assertNotNull(data, "custom_data must be kept");
        return data.copyTag().getByteArray(key).orElseThrow();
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
