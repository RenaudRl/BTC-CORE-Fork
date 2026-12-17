package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.btc.core.config.BTCCoreConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 7.12 Q1C, security review of the creative net: the size of btc-quarantine/ is counted in the bytes written (UTF-8), not in
 * the characters of the text, so an SNBT rich in characters of 4 bytes does not get past quarantine-max-mib.
 */
class ItemQuarantineBytesTest {

    private final int maxMib = BTCCoreConfig.itemComponentsQuarantineMaxMib;

    @BeforeEach
    void room() {
        BTCCoreConfig.itemComponentsQuarantineMaxMib = 1_000_000;
    }

    @AfterEach
    void restore() {
        BTCCoreConfig.itemComponentsQuarantineMaxMib = this.maxMib;
    }

    @Test
    void an_snbt_rich_in_emoji_counts_its_real_bytes() throws Exception {
        final String marker = "e" + Long.toString(System.nanoTime(), 36);
        final String snbt = marker + "😀".repeat(10_000); // 10 000 emoji: 20 000 chars, 40 000 bytes of UTF-8
        final long before = ItemQuarantine.writtenBytes();

        assertTrue(ItemQuarantine.quarantineItem(new Object(), "minecraft:stone", "tester", "emoji", () -> snbt));
        assertTrue(ItemQuarantine.awaitIdle(10_000L));

        final Path written = written(marker);
        assertTrue(written != null, "the file is written");
        final long counted = ItemQuarantine.writtenBytes() - before;
        assertEquals(Files.size(written), counted, "counted as the bytes of the file");
        assertTrue(counted >= snbt.getBytes(StandardCharsets.UTF_8).length, counted + " bytes counted for an SNBT of " + snbt.getBytes(StandardCharsets.UTF_8).length + " bytes");
    }

    @Test
    void a_whole_item_over_the_size_of_the_directory_is_not_written() {
        BTCCoreConfig.itemComponentsQuarantineMaxMib = 0;
        final long before = ItemQuarantine.writtenBytes();

        assertFalse(ItemQuarantine.quarantineItem(new Object(), "minecraft:stone", "tester", "full", () -> "x"));
        assertEquals(before, ItemQuarantine.writtenBytes(), "nothing reserved");
    }

    private static Path written(final String marker) throws Exception {
        try (Stream<Path> files = Files.list(ItemQuarantine.directory())) {
            for (final Path file : files.filter(f -> f.getFileName().toString().endsWith("-item-minecraft_stone.snbt")).toList()) {
                if (Files.readString(file, StandardCharsets.UTF_8).contains(marker)) {
                    return file;
                }
            }
        }
        return null;
    }
}
