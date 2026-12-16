package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.advancements.predicates.DataComponentMatchers;
import net.minecraft.advancements.predicates.ItemPredicate;
import net.minecraft.core.component.DataComponentExactPredicate;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.LockCode;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.ItemLore;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * Scissors-ASP 3090705722 (7.4): the work that a component of an item makes the codecs do is bounded at every
 * boundary. The reported item carried an exact-component predicate in a lock, with a custom_model_data list of
 * some 28 000 entries: a chest stored such items, and saving and loading it every tick starved the server thread.
 */
@AllFeatures
class ItemComponentBudgetTest {

    /** Above the 28 051 entries of the reported item, and above the default budget of a component. */
    private static final int EXPLOIT_LIST_SIZE = 30_000;

    @Test
    void an_oversized_lock_is_removed_before_the_persistent_component_decode_and_the_sibling_stays() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag components = componentsWithOversizedLock();
        components.putInt("minecraft:damage", 1);

        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, components).getOrThrow();

        assertAbsent(decoded, DataComponents.LOCK);
        assertEquals(1, decoded.get(DataComponentMap.EMPTY, DataComponents.DAMAGE));
    }

    @Test
    void the_same_limit_applies_to_any_persistent_component_not_only_the_lock() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag customData = new CompoundTag();
        customData.put("attacker_chosen_list", intList(EXPLOIT_LIST_SIZE));
        CompoundTag components = new CompoundTag();
        components.put("minecraft:custom_data", customData);
        components.putInt("minecraft:repair_cost", 7);

        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, components).getOrThrow();

        assertAbsent(decoded, DataComponents.CUSTOM_DATA);
        assertEquals(7, decoded.get(DataComponentMap.EMPTY, DataComponents.REPAIR_COST));
    }

    @Test
    void an_oversized_lock_is_removed_when_a_stored_item_is_loaded_and_the_valid_remainder_stays() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag item = new CompoundTag();
        item.putString("id", "minecraft:stone");
        item.putInt("count", 1);
        CompoundTag components = componentsWithOversizedLock();
        components.putInt("minecraft:repair_cost", 7);
        item.put("components", components);

        ItemStack decoded = ItemStack.CODEC.parse(ops, item).getOrThrow();

        assertTrue(decoded.get(DataComponents.LOCK) == null, "the lock must be removed");
        assertEquals(7, decoded.get(DataComponents.REPAIR_COST));
    }

    @Test
    void a_component_built_in_memory_beyond_the_limit_is_not_written_out() {
        DataComponentPatch input = DataComponentPatch.builder()
            .set(DataComponents.LOCK, lockWithColors(IntStream.range(0, EXPLOIT_LIST_SIZE).boxed().toList()))
            .set(DataComponents.REPAIR_COST, 7)
            .build();
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        Tag encoded = DataComponentPatch.CODEC.encodeStart(ops, input).getOrThrow();
        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, encoded).getOrThrow();

        assertAbsent(decoded, DataComponents.LOCK);
        assertEquals(7, decoded.get(DataComponentMap.EMPTY, DataComponents.REPAIR_COST));
        assertTrue(((CompoundTag) encoded).get("minecraft:lock") == null, "the lock must not reach the written tag");
    }

    @Test
    void an_ordinary_lock_predicate_round_trips_unchanged() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        DataComponentPatch input = DataComponentPatch.builder()
            .set(DataComponents.LOCK, lockWithColors(List.of(0x123456, 0x654321)))
            .build();

        Tag encoded = DataComponentPatch.CODEC.encodeStart(ops, input).getOrThrow();
        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, encoded).getOrThrow();

        assertNotNull(decoded.get(DataComponentMap.EMPTY, DataComponents.LOCK));
        assertEquals(input.get(DataComponentMap.EMPTY, DataComponents.LOCK), decoded.get(DataComponentMap.EMPTY, DataComponents.LOCK));
    }

    @Test
    void a_shulker_box_full_of_items_with_a_long_lore_and_a_rich_custom_data_is_kept_whole() {
        // The content of BTC: RPG items with a lore of many styled lines and a custom_data of many keys, 27 of them in a box.
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        List<ItemStack> contents = new java.util.ArrayList<>();
        for (int slot = 0; slot < 27; slot++) {
            ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
            List<Component> lore = new java.util.ArrayList<>();
            for (int line = 0; line < 40; line++) {
                lore.add(Component.literal("line " + line + " ").withStyle(ChatFormatting.GOLD)
                    .append(Component.literal("value").withStyle(ChatFormatting.WHITE))
                    .append(Component.literal(" of slot " + slot).withStyle(ChatFormatting.GRAY)));
            }
            sword.set(DataComponents.LORE, new ItemLore(lore));
            CompoundTag custom = new CompoundTag();
            for (int key = 0; key < 60; key++) {
                custom.putString("rpg_stat_" + key, "value_" + key);
            }
            sword.set(DataComponents.CUSTOM_DATA, CustomData.of(custom));
            contents.add(sword);
        }
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));

        Tag encoded = ItemStack.CODEC.encodeStart(ops, shulker).getOrThrow();
        ItemStack decoded = ItemStack.CODEC.parse(ops, encoded).getOrThrow();

        ItemContainerContents kept = decoded.get(DataComponents.CONTAINER);
        assertTrue(kept != null, "the contents of the box must not be removed");
        assertEquals(27, kept.nonEmptyItemCopyStream().count());
        assertEquals(40, kept.nonEmptyItemCopyStream().findFirst().orElseThrow().get(DataComponents.LORE).lines().size());
    }

    @Test
    void with_the_limits_off_an_oversized_component_goes_through_as_it_does_in_paper() {
        ItemComponentLimits before = ItemComponentLimits.current();
        try {
            ItemComponentLimits.configure(ItemComponentLimits.UNBOUNDED);
            RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

            DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, componentsWithOversizedLock()).getOrThrow();

            assertTrue(decoded.get(DataComponentMap.EMPTY, DataComponents.LOCK) != null, "enabled: false bounds nothing");
        } finally {
            ItemComponentLimits.configure(before);
        }
    }

    @Test
    void an_oversized_delimited_network_component_is_skipped_before_its_codec_runs_and_the_sibling_stays() {
        RegistryFriendlyByteBuf input = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            input.writeVarInt(2);
            input.writeVarInt(0);
            writeDelimited(input, DataComponents.LOCK, lockWithColors(IntStream.range(0, EXPLOIT_LIST_SIZE).boxed().toList()));
            writeDelimited(input, DataComponents.REPAIR_COST, 7);

            DataComponentPatch decoded = DataComponentPatch.DELIMITED_STREAM_CODEC.decode(input);

            assertAbsent(decoded, DataComponents.LOCK);
            assertEquals(7, decoded.get(DataComponentMap.EMPTY, DataComponents.REPAIR_COST));
            assertTrue(decoded.wasSanitizedDuringDecode(), "the creative handler is told that a component was stripped");
            assertEquals(0, input.readableBytes());
        } finally {
            input.release();
        }
    }

    /**
     * max_stack_size travels as a plain VarInt but its persistent codec only takes 1 to 99: a client can send a value
     * the codec that measures the component refuses. Left unmeasured it passed the limits, and the chunk or the player
     * holding it failed to save later. What a client sends and the codec cannot write is removed.
     */
    @Test
    void a_component_from_a_client_that_the_persistent_codec_cannot_write_is_removed() {
        RegistryFriendlyByteBuf input = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            input.writeVarInt(2);
            input.writeVarInt(0);
            writeDelimited(input, DataComponents.MAX_STACK_SIZE, 500);
            writeDelimited(input, DataComponents.REPAIR_COST, 7);

            DataComponentPatch decoded = DataComponentPatch.DELIMITED_STREAM_CODEC.decode(input);

            assertAbsent(decoded, DataComponents.MAX_STACK_SIZE);
            assertEquals(7, decoded.get(DataComponentMap.EMPTY, DataComponents.REPAIR_COST));
            assertTrue(decoded.wasSanitizedDuringDecode(), "the creative handler is told that a component was stripped");
        } finally {
            input.release();
        }
    }

    /** What the server builds itself keeps its behaviour: a component the codec refuses is not for the budget to judge. */
    @Test
    void a_component_built_by_the_server_that_the_persistent_codec_refuses_is_left_to_the_real_encoder() {
        DataComponentPatch input = DataComponentPatch.builder().set(DataComponents.MAX_STACK_SIZE, 500).build();
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        assertTrue(DataComponentPatch.CODEC.encodeStart(ops, input).isError(), "the real encoder reports it, as in Paper");
    }

    /** Not assertNull: a failure of that one prints the 30 000 entries of the value it found. */
    private static void assertAbsent(DataComponentPatch patch, DataComponentType<?> type) {
        assertTrue(patch.get(DataComponentMap.EMPTY, type) == null, "the component " + type + " must be removed");
    }

    /**
     * A list with one tag per element, the shape of the reported item. Not an IntArrayTag: since 7.11 a primitive array
     * counts by slices of 1024 elements (see {@code PrimitiveArrayBudgetTest}), only a list costs a node per element.
     */
    private static ListTag intList(int size) {
        ListTag list = new ListTag();
        for (int i = 0; i < size; i++) {
            list.add(IntTag.valueOf(i));
        }
        return list;
    }

    private static CompoundTag componentsWithOversizedLock() {
        CompoundTag customModelData = new CompoundTag();
        customModelData.put("colors", intList(EXPLOIT_LIST_SIZE));
        CompoundTag expectedComponents = new CompoundTag();
        expectedComponents.put("minecraft:custom_model_data", customModelData);
        CompoundTag lock = new CompoundTag();
        lock.put("components", expectedComponents);
        CompoundTag components = new CompoundTag();
        components.put("minecraft:lock", lock);
        return components;
    }

    private static LockCode lockWithColors(List<Integer> colors) {
        CustomModelData customModelData = new CustomModelData(List.of(), List.of(), List.of(), colors);
        DataComponentMatchers matchers = DataComponentMatchers.Builder.components()
            .exact(DataComponentExactPredicate.expect(DataComponents.CUSTOM_MODEL_DATA, customModelData))
            .build();
        return new LockCode(ItemPredicate.Builder.item().withComponents(matchers).build());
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
