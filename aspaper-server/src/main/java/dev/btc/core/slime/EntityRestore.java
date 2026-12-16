package dev.btc.core.slime;

import java.util.Set;
import net.kyori.adventure.nbt.BinaryTagTypes;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;

/**
 * What an entity whose save failed may be written as (6.3): its last saved copy, with everything that carries items taken
 * out. Putting the whole old copy back would give a player the items they had taken out since: empty a donkey's chest,
 * make its save fail, and the chest is full again.
 */
public final class EntityRestore {

    /**
     * The keys of an entity's saved data that hold items or a block with contents, as the entity classes of 26.3 write
     * them: {@code equipment} (every living entity: hands, armor, saddle, body armor), {@code Items} (chested horses and
     * container vehicles), {@code Inventory} (villagers, allays, pillagers, piglins), {@code Item} (item frames, thrown
     * items, fireballs, eyes of ender), {@code item} (item displays, ominous item spawners, the pickup item of arrows),
     * {@code weapon} (the weapon an arrow was fired from), {@code FireworksItem}, {@code carriedBlockState} (endermen) and
     * {@code TileEntityData} (falling blocks, which carry the contents of a chest).
     */
    private static final Set<String> ITEM_KEYS = Set.of("equipment", "Items", "Inventory", "Item", "item", "weapon",
        "FireworksItem", "carriedBlockState", "TileEntityData");
    private static final String PASSENGERS = "Passengers";
    private static final String ITEM_ENTITY = "minecraft:item";

    private EntityRestore() {
    }

    /**
     * Whether the last saved copy of this entity may be written in its place at all: not an item on the ground, which is
     * only the item, and which a player may have picked up since.
     */
    public static boolean restorable(CompoundBinaryTag entity) {
        return !ITEM_ENTITY.equals(entity.getString("id"));
    }

    /** {@code entity} without anything that carries items, its passengers included. */
    public static CompoundBinaryTag withoutItems(CompoundBinaryTag entity) {
        CompoundBinaryTag stripped = entity;
        for (String key : ITEM_KEYS) {
            if (stripped.get(key) != null) stripped = stripped.remove(key, null);
        }
        ListBinaryTag passengers = stripped.getList(PASSENGERS, BinaryTagTypes.COMPOUND);
        if (passengers.size() > 0) {
            ListBinaryTag.Builder<CompoundBinaryTag> kept = ListBinaryTag.builder(BinaryTagTypes.COMPOUND);
            for (int i = 0; i < passengers.size(); i++) {
                kept.add(withoutItems(passengers.getCompound(i)));
            }
            stripped = stripped.put(PASSENGERS, kept.build());
        }
        return stripped;
    }
}
