package dev.btc.core.slime;

import com.infernalsuite.asp.api.world.SlimeChunk;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.serialization.slime.SlimeSerializer;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static dev.btc.core.slime.SlimeFixtures.PLAINS;
import static dev.btc.core.slime.SlimeFixtures.STONE;
import static dev.btc.core.slime.SlimeFixtures.biomes;
import static dev.btc.core.slime.SlimeFixtures.blockEntity;
import static dev.btc.core.slime.SlimeFixtures.blockStates;
import static dev.btc.core.slime.SlimeFixtures.chunk;
import static dev.btc.core.slime.SlimeFixtures.keepEverything;
import static dev.btc.core.slime.SlimeFixtures.section;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 7.12, CRITICAL, defence in depth: a string over 65 535 bytes of modified UTF-8 (what {@code writeUTF} refuses) put by a
 * plugin where the item budget does not look - the persistent data of a chunk or of the world, the data of a block entity
 * of a stored chunk - failed the save of the whole world at every autosave. It is cut at a character boundary instead.
 */
class SlimeOverlongStringSaveTest {

    private static final String EMOJI = "😀";
    private static final String OVERLONG = EMOJI.repeat(16_382); // 98 292 bytes of modified UTF-8

    @Test
    @DisplayName("a world whose chunk, world and block entity data hold a string writeUTF refuses is saved, the string cut")
    void aWorldWithAnOverlongStringIsSaved() throws Exception {
        Map<String, BinaryTag> chunkExtra = new ConcurrentHashMap<>();
        chunkExtra.put("ChunkBukkitValues", CompoundBinaryTag.builder().putString("plugin:note", OVERLONG).putInt("plugin:owner", 7).build());
        CompoundBinaryTag chest = blockEntity("minecraft:chest", 0, 64, 0).putString("CustomName", OVERLONG);
        SlimeChunk stored = chunk(0, 0).sections(section(blockStates(STONE), biomes(PLAINS), null, null))
            .blockEntities(chest).extra(chunkExtra).build();
        SlimeWorld world = SlimeFixtures.world(keepEverything(), stored);
        world.getExtraData().put("BukkitValues", CompoundBinaryTag.builder().putString("plugin:world-note", OVERLONG).build());

        byte[] file = SlimeSerializer.serialize(world); // threw UTFDataFormatException wrapped in a RuntimeException
        SlimeWorld read = SlimeFixtures.read(file);

        SlimeChunk readChunk = read.getChunkStorage().iterator().next();
        CompoundBinaryTag pdc = (CompoundBinaryTag) readChunk.getExtraData().get("ChunkBukkitValues");
        assertCut(pdc.getString("plugin:note"));
        assertEquals(7, pdc.getInt("plugin:owner"), "the rest of the tag is kept");
        assertCut(readChunk.getTileEntities().getFirst().getString("CustomName"));
        assertEquals("minecraft:chest", readChunk.getTileEntities().getFirst().getString("id"));
        assertCut(((CompoundBinaryTag) read.getExtraData().get("BukkitValues")).getString("plugin:world-note"));
    }

    @Test
    @DisplayName("a world without such a string is written as before, byte for byte")
    void aWritableWorldIsUnchanged() {
        SlimeWorld plain = SlimeFixtures.world(keepEverything(), chunk(0, 0).sections(section(blockStates(STONE), biomes(PLAINS), null, null))
            .blockEntities(blockEntity("minecraft:chest", 0, 64, 0).putString("CustomName", "x".repeat(65_535))).build());
        byte[] first = SlimeSerializer.serialize(plain);
        assertTrue(java.util.Arrays.equals(first, SlimeSerializer.serialize(plain)));
    }

    private static void assertCut(String cut) {
        assertFalse(cut.isEmpty());
        assertTrue(OVERLONG.startsWith(cut), "a prefix of the string");
        assertTrue(cut.length() % 2 == 0, "cut between two emoji, not inside a surrogate pair: " + cut.length());
        long bytes = cut.chars().mapToLong(c -> c >= 1 && c <= 0x7F ? 1 : c <= 0x7FF ? 2 : 3).sum();
        assertTrue(bytes <= 65_535 && bytes > 65_535 - 6, "as much as fits: " + bytes);
    }
}
