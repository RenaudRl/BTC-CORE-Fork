package dev.btc.core.slime;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.kyori.adventure.nbt.BinaryTagTypes;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import org.junit.jupiter.api.Test;

class NbtStringsTest {

    @Test
    void a_string_of_exactly_the_limit_can_be_written() {
        assertNull(NbtStrings.firstUnwritable(CompoundBinaryTag.builder().putString("s", "x".repeat(65_535)).build()));
    }

    @Test
    void a_string_one_byte_over_the_limit_cannot() {
        String found = NbtStrings.firstUnwritable(CompoundBinaryTag.builder().putString("s", "x".repeat(65_536)).build());
        assertNotNull(found);
        assertTrue(found.contains("s") && found.contains("65536"), found);
    }

    @Test
    void the_size_is_the_one_of_modified_utf8_not_the_number_of_characters() {
        // 21 846 characters of 3 bytes each = 65 538 bytes; NUL takes 2 bytes
        assertNotNull(NbtStrings.firstUnwritable(CompoundBinaryTag.builder().putString("s", "€".repeat(21_846)).build()));
        assertNull(NbtStrings.firstUnwritable(CompoundBinaryTag.builder().putString("s", "€".repeat(21_845)).build()));
        assertNotNull(NbtStrings.firstUnwritable(CompoundBinaryTag.builder().putString("s", "\0".repeat(32_768)).build()));
    }

    @Test
    void a_key_over_the_limit_cannot() {
        assertNotNull(NbtStrings.firstUnwritable(CompoundBinaryTag.builder().putString("k".repeat(65_536), "v").build()));
    }

    @Test
    void a_string_nested_in_compounds_and_lists_is_found_with_its_path() {
        CompoundBinaryTag deep = CompoundBinaryTag.builder().putString("huge", "x".repeat(70_000)).build();
        ListBinaryTag list = ListBinaryTag.builder(BinaryTagTypes.COMPOUND).add(CompoundBinaryTag.builder().build()).add(deep).build();
        String found = NbtStrings.firstUnwritable(CompoundBinaryTag.builder()
            .put("BukkitValues", CompoundBinaryTag.builder().put("containers", list).build()).build());
        assertNotNull(found);
        assertTrue(found.contains("BukkitValues") && found.contains("containers") && found.contains("huge"), found);
    }

    @Test
    void a_string_in_a_list_of_strings_is_found() {
        ListBinaryTag strings = ListBinaryTag.builder(BinaryTagTypes.STRING).add(StringBinaryTag.stringBinaryTag("ok"))
            .add(StringBinaryTag.stringBinaryTag("x".repeat(70_000))).build();
        assertNotNull(NbtStrings.firstUnwritable(CompoundBinaryTag.builder().put("l", strings).build()));
    }
}
