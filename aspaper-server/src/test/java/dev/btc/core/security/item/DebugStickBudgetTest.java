package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DebugStickState;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.Property;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * Scissors-ASP 70ecf94ad4 (7.10): a debug stick keeps one selected property per block type it was used on. Its codec
 * only takes registered blocks and their real properties, so the registry bounds it; the budget of a component made
 * the stick of a creative player who had used it on many blocks lose its state when the creative inventory sent it
 * back to the server.
 */
@AllFeatures
class DebugStickBudgetTest {

    /** A stick used on every block of the registry, and a budget small enough that this is more than a component may weigh. */
    private static DebugStickState wellUsedStick() {
        Map<Holder<Block>, Property<?>> properties = new LinkedHashMap<>();
        RegistryHelper.registryAccess().lookupOrThrow(Registries.BLOCK).listElements().forEach(block ->
            block.value().getStateDefinition().getProperties().stream().findFirst().ifPresent(property -> properties.put(block, property)));
        return new DebugStickState(Map.copyOf(properties));
    }

    @Test
    void a_stick_used_on_many_blocks_keeps_its_state_through_the_persistent_codec() {
        ItemComponentLimits before = ItemComponentLimits.current();
        try {
            ItemComponentLimits.configure(new ItemComponentLimits(32, 1_024L, 4_096L, 262_144L, 65_536, 262_144, 262_144L, 4_194_304L, 1_048_576));
            DebugStickState state = wellUsedStick();
            RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
            ItemStack stick = new ItemStack(Items.DEBUG_STICK);
            stick.set(DataComponents.DEBUG_STICK_STATE, state);

            Tag saved = ItemStack.CODEC.encodeStart(ops, stick).getOrThrow();
            ItemStack loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();

            assertTrue(state.equals(loaded.get(DataComponents.DEBUG_STICK_STATE)), "the state of the stick must be kept");
        } finally {
            ItemComponentLimits.configure(before);
        }
    }

    /** With the default limits the stick of every block already fits: the exemption matters for a server that lowers them. */
    @Test
    void a_stick_used_on_every_block_fits_the_default_limits() {
        DebugStickState state = wellUsedStick();
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ItemStack stick = new ItemStack(Items.DEBUG_STICK);
        stick.set(DataComponents.DEBUG_STICK_STATE, state);

        Tag saved = ItemStack.CODEC.encodeStart(ops, stick).getOrThrow();
        ItemStack loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();

        assertTrue(state.equals(loaded.get(DataComponents.DEBUG_STICK_STATE)), "the state of the stick must be kept");
    }

    @Test
    void a_stick_sent_back_by_the_creative_inventory_keeps_its_state() {
        ItemComponentLimits before = ItemComponentLimits.current();
        try {
            // The limits of the component, with room for the book allowance of the bytes of a client, as in the stick of the report.
            ItemComponentLimits.configure(new ItemComponentLimits(32, 1_024L, 4_096L, 262_144L, 4_096, 262_144, 262_144L, 4_194_304L, 1_048_576));
            DebugStickState state = wellUsedStick();
            RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
            RegistryFriendlyByteBuf framed = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
            try {
                DataComponentType.STREAM_CODEC.encode(buffer, DataComponents.DEBUG_STICK_STATE);
                RegistryFriendlyByteBuf component = new RegistryFriendlyByteBuf(Unpooled.buffer(), buffer);
                DataComponents.DEBUG_STICK_STATE.streamCodec().encode(component, state);
                buffer.writeVarInt(component.readableBytes());
                buffer.writeBytes(component);
                component.release();
                framed.writeVarInt(1);
                framed.writeVarInt(0);
                framed.writeBytes(buffer);

                DataComponentPatch decoded = DataComponentPatch.DELIMITED_STREAM_CODEC.decode(framed);

                assertTrue(state.equals(decoded.get(DataComponentMap.EMPTY, DataComponents.DEBUG_STICK_STATE)), "the state of the stick must be kept");
                assertFalse(decoded.wasSanitizedDuringDecode(), "nothing was stripped, the client is not corrected");
                assertEquals(0, framed.readableBytes());
            } finally {
                buffer.release();
                framed.release();
            }
        } finally {
            ItemComponentLimits.configure(before);
        }
    }
}
