package com.infernalsuite.asp.skeleton;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.IntArrayBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;

/**
 * BTC-CORE (6.6): new UUIDs for the entities of a cloned world. Two islands cloned from the same model used to carry the same
 * entity UUIDs, so {@code Bukkit.getEntity(uuid)} and every plugin that indexes entities by UUID confused them.
 *
 * <p>Entities are saved with their UUID as four ints ({@code UUID}), root entities and passengers alike ({@code Passengers}
 * nests whole entities). A reference to another entity is the same four ints: a leash to an entity ({@code leash}; to a fence
 * post it is three ints, a position), an owner ({@code Owner}), what a mob is angry at, what a trial spawner remembers
 * ({@code current_mobs}), and so on. So every UUID found in the entities of the world is given a new one, and every four-int array
 * that equals one of them, anywhere in an entity or a block entity, follows. A UUID that is not an entity of the world (a player)
 * is left as it is. A reference a plugin keeps in its own data in another form (a string, two longs) is not followed.
 */
final class CloneEntityUuids {

    private CloneEntityUuids() {
    }

    /** The new UUID of every entity UUID that appears in the entities of {@code entitiesOfChunks}, passengers included. */
    static Map<UUID, UUID> newUuids(Iterable<List<CompoundBinaryTag>> entitiesOfChunks) {
        Map<UUID, UUID> renamed = new HashMap<>();
        for (List<CompoundBinaryTag> entities : entitiesOfChunks) {
            for (CompoundBinaryTag entity : entities) collect(entity, renamed);
        }
        return renamed;
    }

    private static void collect(CompoundBinaryTag entity, Map<UUID, UUID> renamed) {
        UUID own = uuid(entity.get("UUID"));
        if (own != null) renamed.putIfAbsent(own, UUID.randomUUID());
        if (entity.get("Passengers") instanceof ListBinaryTag passengers) {
            for (BinaryTag passenger : passengers) {
                if (passenger instanceof CompoundBinaryTag compound) collect(compound, renamed);
            }
        }
    }

    /** Every tag of {@code tags} with the four-int arrays that are keys of {@code renamed} replaced: a new, mutable list. */
    static List<CompoundBinaryTag> rewriteAll(List<CompoundBinaryTag> tags, Map<UUID, UUID> renamed) {
        List<CompoundBinaryTag> rewritten = new ArrayList<>(tags.size());
        for (CompoundBinaryTag tag : tags) {
            rewritten.add(renamed.isEmpty() ? tag : (CompoundBinaryTag) rewrite(tag, renamed));
        }
        return rewritten;
    }

    /** {@code tag} with every four-int array that is a key of {@code renamed} replaced; the same instance when nothing changes. */
    private static BinaryTag rewrite(BinaryTag tag, Map<UUID, UUID> renamed) {
        if (tag instanceof IntArrayBinaryTag ints) {
            UUID current = uuid(ints);
            UUID next = current == null ? null : renamed.get(current);
            if (next == null) return tag;
            long most = next.getMostSignificantBits();
            long least = next.getLeastSignificantBits();
            return IntArrayBinaryTag.intArrayBinaryTag((int) (most >> 32), (int) most, (int) (least >> 32), (int) least);
        }
        if (tag instanceof CompoundBinaryTag compound) {
            CompoundBinaryTag result = compound;
            for (String key : compound.keySet()) {
                BinaryTag value = compound.get(key);
                BinaryTag rewritten = rewrite(value, renamed);
                if (rewritten != value) result = result.put(key, rewritten);
            }
            return result;
        }
        if (tag instanceof ListBinaryTag list && !list.isEmpty()) {
            List<BinaryTag> elements = new ArrayList<>(list.size());
            boolean changed = false;
            for (BinaryTag element : list) {
                BinaryTag rewritten = rewrite(element, renamed);
                changed |= rewritten != element;
                elements.add(rewritten);
            }
            return changed ? ListBinaryTag.listBinaryTag(list.elementType(), elements) : tag;
        }
        return tag;
    }

    /** The UUID in four ints, or {@code null} for anything else. */
    private static UUID uuid(BinaryTag tag) {
        if (!(tag instanceof IntArrayBinaryTag ints)) return null;
        int[] value = ints.value();
        if (value.length != 4) return null;
        return new UUID(((long) value[0] << 32) | (value[1] & 0xFFFFFFFFL), ((long) value[2] << 32) | (value[3] & 0xFFFFFFFFL));
    }
}
