package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 7.11, security review: a carrier (box, bundle, projectiles) has a budget of its own and is not part of the total of the
 * item, so an item that holds several of them, each just under its budget, held several budgets. The carriers of one item
 * together share one carrier budget: nodes, string characters and, for a client, bytes.
 */
@AllFeatures
class CarrierTotalBudgetTest {

    private final ItemComponentLimits before = ItemComponentLimits.current();

    @AfterEach
    void restoreLimits() {
        ItemComponentLimits.configure(this.before);
    }

    /** A carrier budget of 1 000 nodes: one holder of 450 or 650 nodes fits, the three together (1 550) do not. */
    private static void smallCarrierBudget() {
        ItemComponentLimits.configure(new ItemComponentLimits(32, 5_000L, 100_000L, 1_000_000L, 65_536, 262_144, 1_000L, 4_194_304L, 1_048_576));
    }

    private static ItemStackTemplate sword(int keys, String tag) {
        CompoundTag custom = new CompoundTag();
        for (int i = 0; i < keys; i++) {
            custom.putString(tag + i, "v");
        }
        return new ItemStackTemplate(Items.DIAMOND_SWORD, DataComponentPatch.builder().set(DataComponents.CUSTOM_DATA, CustomData.of(custom)).build());
    }

    /** Two swords of 100 keys (about 450 nodes with the rest) per carrier, three for the bundle (about 650: the heaviest). */
    private static DataComponentPatch threeCarriers() {
        List<ItemStack> boxed = new ArrayList<>();
        boxed.add(sword(100, "a").create());
        boxed.add(sword(100, "b").create());
        return DataComponentPatch.builder()
            .set(DataComponents.CONTAINER, ItemContainerContents.fromItems(boxed))
            .set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(sword(100, "c"), sword(100, "d"), sword(100, "e"))))
            .set(DataComponents.CHARGED_PROJECTILES, new ChargedProjectiles(List.of(sword(100, "f"), sword(100, "g"))))
            .build();
    }

    @Test
    void each_carrier_under_the_budget_but_over_it_together_loses_the_heaviest_when_stored() {
        smallCarrierBudget();
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        CompoundTag encoded = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, threeCarriers()).getOrThrow();

        assertNull(encoded.get("minecraft:bundle_contents"), "the heaviest carrier goes: " + encoded.keySet());
        assertNotNull(encoded.get("minecraft:container"));
        assertNotNull(encoded.get("minecraft:charged_projectiles"));
    }

    @Test
    void the_same_when_loaded() {
        smallCarrierBudget();
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ItemComponentLimits.configure(this.before); // written without the cap, read with it
        CompoundTag stored = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, threeCarriers()).getOrThrow();
        assertEquals(3, stored.size(), "all three were written with the default budget");
        smallCarrierBudget();

        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, stored).getOrThrow();

        assertNull(decoded.get(DataComponentMap.EMPTY, DataComponents.BUNDLE_CONTENTS), "the heaviest carrier goes");
        assertNotNull(decoded.get(DataComponentMap.EMPTY, DataComponents.CONTAINER));
        assertNotNull(decoded.get(DataComponentMap.EMPTY, DataComponents.CHARGED_PROJECTILES));
    }

    @Test
    void the_same_when_sent() {
        smallCarrierBudget();

        DataComponentPatch sent = threeCarriers().sanitizedForNetworkEncode(RegistryHelper.registryAccess());

        assertNull(sent.get(DataComponentMap.EMPTY, DataComponents.BUNDLE_CONTENTS), "the heaviest carrier goes");
        assertNotNull(sent.get(DataComponentMap.EMPTY, DataComponents.CONTAINER));
    }

    @Test
    void one_carrier_under_the_budget_is_kept() {
        smallCarrierBudget();
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        DataComponentPatch one = DataComponentPatch.builder().set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(sword(100, "c"), sword(100, "d"), sword(100, "e")))).build();

        CompoundTag encoded = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, one).getOrThrow();

        assertNotNull(encoded.get("minecraft:bundle_contents"));
    }

    @Test
    void the_bytes_a_client_sends_for_all_carriers_together_do_not_pass_one_carrier_budget() {
        // About 200 bytes for the box (40 plain items), about 160 for the bundle: each under 300, together over.
        ItemComponentLimits.configure(new ItemComponentLimits(32, 16_384L, 65_536L, 262_144L, 65_536, 262_144, 262_144L, 4_194_304L, 300));
        RegistryFriendlyByteBuf input = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryHelper.registryAccess());
        try {
            List<ItemStack> plain = new ArrayList<>();
            List<ItemStackTemplate> templates = new ArrayList<>();
            for (int i = 0; i < 40; i++) {
                plain.add(new ItemStack(Items.COBBLESTONE));
                templates.add(new ItemStackTemplate(Items.COBBLESTONE));
            }
            input.writeVarInt(2);
            input.writeVarInt(0);
            writeDelimited(input, DataComponents.CONTAINER, ItemContainerContents.fromItems(plain));
            writeDelimited(input, DataComponents.BUNDLE_CONTENTS, new BundleContents(templates));

            DataComponentPatch decoded = DataComponentPatch.DELIMITED_STREAM_CODEC.decode(input);

            assertNotNull(decoded.get(DataComponentMap.EMPTY, DataComponents.CONTAINER), "the first carrier fits");
            assertNull(decoded.get(DataComponentMap.EMPTY, DataComponents.BUNDLE_CONTENTS), "the second one is over the budget of the carriers together");
            assertTrue(decoded.wasSanitizedDuringDecode());
        } finally {
            input.release();
        }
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
