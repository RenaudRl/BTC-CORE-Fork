package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.handler.codec.DecoderException;
import io.papermc.paper.util.CountingOps;
import java.util.List;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import org.bukkit.support.RegistryHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 7.12, CRITICAL: the budget of a component counted the characters of a string, not the bytes the NBT format writes it
 * with. 16 382 emoji are 32 764 characters, 65 528 bytes on the wire (under the limit of a component) but 98 292 bytes of
 * modified UTF-8, which {@code DataOutput#writeUTF} refuses: the save of a Slime world failed, a block update kicked its
 * viewers. A string over 65 535 bytes of modified UTF-8 is now over the budget, so the component is removed.
 */
class ModifiedUtf8StringBudgetTest {

    @org.junit.jupiter.api.BeforeAll
    static void registries() {
        ClientWire.setUpRegistriesAndItemSanitizer();
    }

    private static final String EMOJI = "😀"; // U+1F600, two chars, 4 bytes of UTF-8, 6 of modified UTF-8
    private static final String OVERLONG = EMOJI.repeat(16_382);

    private final ItemComponentLimits before = ItemComponentLimits.current();

    @AfterEach
    void restoreLimits() {
        ItemComponentLimits.configure(this.before);
    }

    private static ItemStack withStrings(final String string) {
        final ItemStack stack = new ItemStack(Items.STICK);
        stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(), List.of(), List.of(string), List.of()));
        return stack;
    }

    /** What a creative client sends: the item is written as the client writes it, unmeasured, and read by the packet codec. */
    private static ItemStack receivedInCreative(final ItemStack sent) {
        ItemComponentLimits.configure(ItemComponentLimits.DEFAULTS);
        return ClientWire.receivedInCreative(sent);
    }

    @Test
    void emoji_strings_over_65535_bytes_of_modified_utf8_are_removed_when_a_creative_client_sends_them() {
        final ItemStack received = receivedInCreative(withStrings(OVERLONG));

        assertEquals(Items.STICK, received.getItem(), "the item stays");
        assertNull(received.get(DataComponents.CUSTOM_MODEL_DATA),
            "custom_model_data with a string writeUTF refuses is removed");
        assertTrue(received.wereComponentsSanitizedDuringDecode(), "the slot is sent back to the client");
    }

    @Test
    void a_long_ascii_string_that_fits_writeutf_is_kept() {
        final String ascii = "a".repeat(32_000); // 32 000 bytes: content that is long but writable stays

        final ItemStack received = receivedInCreative(withStrings(ascii));

        final CustomModelData kept = received.get(DataComponents.CUSTOM_MODEL_DATA);
        assertNotNull(kept);
        assertEquals(ascii, kept.strings().getFirst());
        assertFalse(received.wereComponentsSanitizedDuringDecode());
    }

    @Test
    void an_item_built_by_a_plugin_with_such_a_string_loses_the_component_when_stored() {
        final RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        final CompoundTag encoded = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, withStrings(OVERLONG).getComponentsPatch()).getOrThrow();

        assertNull(encoded.get("minecraft:custom_model_data"), "stored, the string would fail the save of the world: " + encoded.keySet());
    }

    @Test
    void counting_ops_bounds_the_modified_utf8_length_of_one_string() {
        final CountingOps ops = new CountingOps(32, Long.MAX_VALUE, Long.MAX_VALUE);

        assertDoesNotThrow(() -> ops.createString("x".repeat(65_535)));
        assertThrows(DecoderException.class, () -> ops.createString("x".repeat(65_536)));
        assertDoesNotThrow(() -> ops.createString("€".repeat(21_845)), "3 bytes each: 65 535");
        assertThrows(DecoderException.class, () -> ops.createString("€".repeat(21_846)));
        assertThrows(DecoderException.class, () -> ops.createString("\0".repeat(32_768)), "NUL takes 2 bytes in modified UTF-8");
        assertDoesNotThrow(() -> ops.createString("\0".repeat(32_767)));
        assertThrows(DecoderException.class, () -> CountingOps.INSTANCE.createString(OVERLONG), "the depth-only counter bounds it too");
    }
}
