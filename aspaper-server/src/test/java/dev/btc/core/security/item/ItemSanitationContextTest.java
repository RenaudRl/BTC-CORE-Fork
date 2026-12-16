package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.stream.Stream;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * 7.11, security review: what the console line says about an item comes from a client (the id of the item it sent, the
 * name of a player). A line break or a control character in it must not forge a second line of the log.
 */
@AllFeatures
class ItemSanitationContextTest {

    @Test
    void an_item_id_with_a_line_break_is_not_kept_it_reads_invalid() {
        assertEquals("<invalid>", describeItemWhileDecoding("minecraft:diamond_sword\n[ERROR] forged line"));
        assertEquals("<invalid>", describeItemWhileDecoding("\u001b[31mred"));
    }

    @Test
    void an_id_that_is_well_formed_but_not_an_item_reads_invalid_and_a_real_one_is_kept() {
        assertEquals("<invalid>", describeItemWhileDecoding("minecraft:no_such_item"));
        assertEquals("minecraft:diamond_sword", describeItemWhileDecoding("minecraft:diamond_sword"));
    }

    @Test
    void a_holder_has_its_control_characters_replaced_and_is_cut_at_64_characters() {
        Object previous = ItemSanitationContext.enterHolder("evil\r\nFAKE LINE\u001b[31m" + "x".repeat(200));
        try {
            String holder = ItemSanitationContext.describeHolder();

            assertTrue(holder != null && holder.length() <= 64, String.valueOf(holder));
            assertTrue(holder.chars().noneMatch(Character::isISOControl), "control characters: " + holder);
            assertTrue(holder.startsWith("evil??FAKE LINE?"), holder);
        } finally {
            ItemSanitationContext.exitHolder(previous);
        }
    }

    @Test
    void one_function_cleans_what_a_client_chose() {
        assertEquals("a?b?c", ItemSanitationContext.sanitize("a\nb\u0000c"));
        assertEquals("a?b", ItemSanitationContext.sanitize("a b"));
        assertEquals(64, ItemSanitationContext.sanitize("y".repeat(1000)).length());
        assertNull(ItemSanitationContext.describeHolder());
    }

    private static String describeItemWhileDecoding(String id) {
        String[] seen = new String[1];
        MapCodec<String> probe = new MapCodec<>() {
            @Override
            public <T> Stream<T> keys(final DynamicOps<T> ops) {
                return Stream.empty();
            }

            @Override
            public <T> DataResult<String> decode(final DynamicOps<T> ops, final MapLike<T> input) {
                seen[0] = ItemSanitationContext.describeItem();
                return DataResult.success("decoded");
            }

            @Override
            public <T> RecordBuilder<T> encode(final String input, final DynamicOps<T> ops, final RecordBuilder<T> prefix) {
                return prefix;
            }
        };
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        MapLike<Tag> input = NbtOps.INSTANCE.getMap(tag).getOrThrow();

        ItemSanitationContext.contextual(probe, string -> string).decode(NbtOps.INSTANCE, input).getOrThrow();

        assertEquals("<unknown>", ItemSanitationContext.describeItem(), "the context is given back");
        return seen[0];
    }
}
