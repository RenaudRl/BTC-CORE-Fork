package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * 7.12, MEDIUM: the measure of a carrier encodes its items with the codec that measures, and that codec measured each nested
 * item before encoding it again, so each level of nesting doubled the work. NestedComponentMeasureTest saw it linear only
 * because the encoder cache of the components (512 entries, shared) returned the second encode; here a sibling at each level
 * holds 256 items with a distinct name, item name and model each (768 cached values), which evicts the cache between the two
 * encodes. During a measure, a nested patch is no longer measured again: the measure outside already counts it.
 */
@AllFeatures
class EvictedCacheNestedMeasureTest {

    private static final AtomicInteger UNIQUE = new AtomicInteger();

    /** A box of 256 sticks, each with a name, an item name and a model nobody encoded before. */
    private static ItemStack evictor() {
        final List<ItemStack> sticks = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            final int unique = UNIQUE.incrementAndGet();
            final ItemStack stick = new ItemStack(Items.STICK);
            stick.set(DataComponents.CUSTOM_NAME, Component.literal("name " + unique));
            stick.set(DataComponents.ITEM_NAME, Component.literal("item " + unique));
            stick.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("btc", "model_" + unique));
            sticks.add(stick);
        }
        final ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(sticks));
        return box;
    }

    /** {@code levels} shulker boxes, each holding the next one and an evictor, around a sword. */
    private static ItemStack nested(final int levels) {
        ItemStack inner = new ItemStack(Items.DIAMOND_SWORD);
        inner.set(DataComponents.REPAIR_COST, UNIQUE.incrementAndGet());
        for (int i = 0; i < levels; i++) {
            final ItemStack box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(inner, evictor())));
            inner = box;
        }
        return inner;
    }

    private static long work(final Runnable action) {
        final long start = ItemComponentLimits.measurements();
        action.run();
        return ItemComponentLimits.measurements() - start;
    }

    @Test
    void nested_carriers_with_evicting_siblings_are_measured_in_linear_work_when_stored() {
        final RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        final ItemStack two = nested(2);
        final ItemStack five = nested(5);

        final long costTwo = work(() -> ItemStack.CODEC.encodeStart(ops, two).getOrThrow());
        final long costFive = work(() -> ItemStack.CODEC.encodeStart(ops, five).getOrThrow());

        System.out.println("persistent encode: " + costTwo + " measures for 2 levels, " + costFive + " for 5");
        // linear: about 770 measures a level, so 5 levels cost 2.5 times 2 levels; a doubling per level costs 8 times
        assertTrue(costFive <= 3 * costTwo, "persistent encode: " + costTwo + " measures for 2 levels, " + costFive + " for 5");
    }

    @Test
    void nested_carriers_with_evicting_siblings_are_measured_in_linear_work_when_sent() {
        final DataComponentPatch two = ItemStackTemplate.fromStack(nested(2)).components();
        final DataComponentPatch five = ItemStackTemplate.fromStack(nested(5)).components();

        final long costTwo = work(() -> two.sanitizedForNetworkEncode(RegistryHelper.registryAccess()));
        final long costFive = work(() -> five.sanitizedForNetworkEncode(RegistryHelper.registryAccess()));

        System.out.println("network encode: " + costTwo + " measures for 2 levels, " + costFive + " for 5");
        assertTrue(costFive <= 3 * costTwo, "network encode: " + costTwo + " measures for 2 levels, " + costFive + " for 5");
    }

    @Test
    void a_nested_component_over_its_limit_is_still_removed_and_the_carrier_kept() {
        final RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        final ItemStack heavy = new ItemStack(Items.STICK);
        final net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        for (int i = 0; i < 20_000; i++) {
            list.add(net.minecraft.nbt.IntTag.valueOf(i)); // 20 001 nodes: over the 16 384 of one component, under the 262 144 of a carrier
        }
        final CompoundTag custom = new CompoundTag();
        custom.put("list", list);
        heavy.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(custom));
        heavy.set(DataComponents.CUSTOM_NAME, Component.literal("kept"));
        final ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(heavy)));

        final ItemStack decoded = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, box).getOrThrow()).getOrThrow();

        final ItemContainerContents contents = decoded.get(DataComponents.CONTAINER);
        assertNotNull(contents);
        final ItemStack inside = contents.nonEmptyItemCopyStream().findFirst().orElseThrow();
        assertEquals(Component.literal("kept"), inside.get(DataComponents.CUSTOM_NAME), "the box and its item stay");
        assertEquals(net.minecraft.world.item.component.CustomData.EMPTY, inside.getOrDefault(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY),
            "the nested component over its own limit is removed");
    }
}
