package dev.btc.core.slime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.kyori.adventure.nbt.BinaryTagTypes;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import org.junit.jupiter.api.Test;

class EntityRestoreTest {

    private static CompoundBinaryTag stack(String id) {
        return CompoundBinaryTag.builder().putString("id", id).putInt("count", 1).build();
    }

    private static ListBinaryTag listOf(CompoundBinaryTag... tags) {
        ListBinaryTag.Builder<CompoundBinaryTag> builder = ListBinaryTag.builder(BinaryTagTypes.COMPOUND);
        for (CompoundBinaryTag tag : tags) builder.add(tag);
        return builder.build();
    }

    @Test
    void every_key_that_carries_items_is_taken_out_and_the_rest_is_kept() {
        CompoundBinaryTag saved = CompoundBinaryTag.builder()
            .putString("id", "minecraft:donkey")
            .putIntArray("UUID", new int[] {1, 2, 3, 4})
            .putFloat("Health", 12.0F)
            .put("equipment", CompoundBinaryTag.builder().put("saddle", stack("minecraft:saddle")).build())
            .put("Items", listOf(stack("minecraft:diamond")))
            .put("Inventory", listOf(stack("minecraft:emerald")))
            .put("Item", stack("minecraft:stone"))
            .put("item", stack("minecraft:stone"))
            .put("weapon", stack("minecraft:bow"))
            .put("FireworksItem", stack("minecraft:firework_rocket"))
            .put("carriedBlockState", CompoundBinaryTag.builder().putString("Name", "minecraft:chest").build())
            .put("TileEntityData", CompoundBinaryTag.builder().put("Items", listOf(stack("minecraft:stone"))).build())
            .putBoolean("ChestedHorse", true)
            .put("BukkitValues", CompoundBinaryTag.builder().putString("btc:owner", "Renaud").build())
            .build();

        CompoundBinaryTag restored = EntityRestore.withoutItems(saved);

        assertEquals(java.util.Set.of("id", "UUID", "Health", "ChestedHorse", "BukkitValues"), restored.keySet());
        assertEquals(saved.get("BukkitValues"), restored.get("BukkitValues"));
    }

    @Test
    void the_items_of_the_passengers_are_taken_out_too() {
        CompoundBinaryTag rider = CompoundBinaryTag.builder().putString("id", "minecraft:zombie")
            .put("equipment", CompoundBinaryTag.builder().put("mainhand", stack("minecraft:iron_sword")).build())
            .put("Passengers", listOf(CompoundBinaryTag.builder().putString("id", "minecraft:chicken")
                .put("equipment", CompoundBinaryTag.builder().put("head", stack("minecraft:iron_helmet")).build()).build()))
            .build();
        CompoundBinaryTag horse = CompoundBinaryTag.builder().putString("id", "minecraft:horse").put("Passengers", listOf(rider)).build();

        CompoundBinaryTag restored = EntityRestore.withoutItems(horse);

        CompoundBinaryTag restoredRider = restored.getList("Passengers", BinaryTagTypes.COMPOUND).getCompound(0);
        assertEquals("minecraft:zombie", restoredRider.getString("id"));
        assertFalse(restoredRider.keySet().contains("equipment"));
        CompoundBinaryTag restoredChicken = restoredRider.getList("Passengers", BinaryTagTypes.COMPOUND).getCompound(0);
        assertEquals("minecraft:chicken", restoredChicken.getString("id"));
        assertFalse(restoredChicken.keySet().contains("equipment"));
    }

    @Test
    void an_entity_without_items_is_returned_as_it_is() {
        CompoundBinaryTag pig = CompoundBinaryTag.builder().putString("id", "minecraft:pig").putFloat("Health", 10.0F).build();
        assertEquals(pig, EntityRestore.withoutItems(pig));
    }

    @Test
    void an_item_lying_on_the_ground_is_never_restored() {
        assertFalse(EntityRestore.restorable(CompoundBinaryTag.builder().putString("id", "minecraft:item").put("Item", stack("minecraft:stone")).build()));
        assertTrue(EntityRestore.restorable(CompoundBinaryTag.builder().putString("id", "minecraft:pig").build()));
    }
}
