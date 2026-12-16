package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.resources.RegistryOps;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * 7.11 (MEDIUM, the report said 2^d): the measure of a container encodes its items with the codec that measures. It does
 * not double per level of nesting in this tree: the box, the bundle and the projectiles have an encoder cache
 * (DataComponents.ENCODER_CACHE) that probably returns the first encode of an equal value to the second one made right
 * after by the real encoder (inferred from the counts, the cache was not switched off). A shulker nested d levels costs about 2d + 1 components measured, whatever the path (stored, loaded,
 * sent, received). This test keeps it so: the values are unique per call, so the cache holds nothing from another test.
 * The work is counted in components measured (ItemComponentLimits.measurements), not timed.
 */
@AllFeatures
class NestedComponentMeasureTest {

    private static final java.util.concurrent.atomic.AtomicInteger UNIQUE = new java.util.concurrent.atomic.AtomicInteger();

    @Test
    void a_shulker_nested_six_levels_is_measured_in_linear_work_when_stored() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ItemStack three = nestedShulkers(3);
        ItemStack six = nestedShulkers(6);

        long costThree = work(() -> ItemStack.CODEC.encodeStart(ops, three).getOrThrow());
        long costSix = work(() -> ItemStack.CODEC.encodeStart(ops, six).getOrThrow());

        assertTrue(costSix <= 3 * costThree, "persistent encode: " + costThree + " measures for 3 levels, " + costSix + " for 6 (a doubling per level would be 8 times)");
        assertTrue(costSix <= 40, "persistent encode of 6 levels: " + costSix);
    }

    @Test
    void a_shulker_nested_six_levels_is_measured_in_linear_work_when_loaded() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        Tag three = ItemStack.CODEC.encodeStart(ops, nestedShulkers(3)).getOrThrow();
        Tag six = ItemStack.CODEC.encodeStart(ops, nestedShulkers(6)).getOrThrow();

        long costThree = work(() -> ItemStack.CODEC.parse(ops, three).getOrThrow());
        long costSix = work(() -> ItemStack.CODEC.parse(ops, six).getOrThrow());

        assertTrue(costSix <= 3 * costThree, "persistent decode: " + costThree + " measures for 3 levels, " + costSix + " for 6");
        assertTrue(costSix <= 40, "persistent decode of 6 levels: " + costSix);
    }

    @Test
    void a_shulker_nested_six_levels_is_measured_in_linear_work_when_sent() {
        DataComponentPatch three = ItemStackTemplate.fromStack(nestedShulkers(3)).components();
        DataComponentPatch six = ItemStackTemplate.fromStack(nestedShulkers(6)).components();

        long costThree = work(() -> three.sanitizedForNetworkEncode(RegistryHelper.registryAccess()));
        long costSix = work(() -> six.sanitizedForNetworkEncode(RegistryHelper.registryAccess()));

        assertTrue(costSix <= 3 * costThree, "network encode: " + costThree + " measures for 3 levels, " + costSix + " for 6");
        assertTrue(costSix <= 40, "network encode of 6 levels: " + costSix);
    }

    @Test
    void a_shulker_nested_six_levels_is_measured_in_linear_work_when_a_client_sends_it() {
        long costThree = work(() -> decodeWire(3));
        long costSix = work(() -> decodeWire(6));

        assertTrue(costSix <= 3 * costThree, "network decode: " + costThree + " measures for 3 levels, " + costSix + " for 6");
        assertTrue(costSix <= 40, "network decode of 6 levels: " + costSix);
    }

    @Test
    void the_content_of_a_nested_shulker_survives_the_shortcut() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        ItemStack decoded = ItemStack.CODEC.parse(ops, ItemStack.CODEC.encodeStart(ops, nestedShulkers(6)).getOrThrow()).getOrThrow();

        ItemStack current = decoded;
        for (int level = 0; level < 6; level++) {
            ItemContainerContents contents = current.get(DataComponents.CONTAINER);
            assertNotNull(contents, "level " + level + " keeps its content");
            current = contents.nonEmptyItemCopyStream().findFirst().orElseThrow();
        }
        assertEquals(Items.DIAMOND_SWORD, current.getItem());
    }


    /** A shulker holding a shulker ... holding a sword, {@code levels} shulkers in all. */
    private static ItemStack nestedShulkers(int levels) {
        ItemStack inner = new ItemStack(Items.DIAMOND_SWORD);
        inner.set(DataComponents.REPAIR_COST, UNIQUE.incrementAndGet()); // a value nobody encoded before: the encoder cache of the components must not hide the work
        for (int i = 0; i < levels; i++) {
            ItemStack box = new ItemStack(Items.SHULKER_BOX);
            box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(inner)));
            inner = box;
        }
        return inner;
    }

    private static long work(Runnable action) {
        long start = ItemComponentLimits.measurements();
        action.run();
        long cost = ItemComponentLimits.measurements() - start;
        return cost;
    }

    /** The patch of a shulker that nests {@code levels} shulkers, as a client writes it (hand-built, the encoder needs a running server). */
    private static void decodeWire(int levels) {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            writePatchWithContainer(buffer, levels);
            DataComponentPatch decoded = DataComponentPatch.STREAM_CODEC.decode(buffer);
            assertNotNull(decoded.get(DataComponentMap.EMPTY, DataComponents.CONTAINER), "the content is kept");
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    /** One positive component (a container) holding one item that holds {@code levels - 1} more levels, then a sword. */
    private static void writePatchWithContainer(RegistryFriendlyByteBuf buffer, int levels) {
        buffer.writeVarInt(1);
        buffer.writeVarInt(0);
        DataComponentType.STREAM_CODEC.encode(buffer, DataComponents.CONTAINER);
        buffer.writeVarInt(1); // one slot
        buffer.writeBoolean(true); // present
        if (levels > 1) {
            Item.STREAM_CODEC.encode(buffer, Items.SHULKER_BOX.builtInRegistryHolder());
            buffer.writeVarInt(1);
            writePatchWithContainer(buffer, levels - 1);
        } else {
            Item.STREAM_CODEC.encode(buffer, Items.DIAMOND_SWORD.builtInRegistryHolder());
            buffer.writeVarInt(1);
            buffer.writeVarInt(0);
            buffer.writeVarInt(0);
        }
    }
}
