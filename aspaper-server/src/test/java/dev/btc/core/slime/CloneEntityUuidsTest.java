package dev.btc.core.slime;

import static dev.btc.core.slime.SlimeFixtures.blockEntity;
import static dev.btc.core.slime.SlimeFixtures.chunk;
import static dev.btc.core.slime.SlimeFixtures.entity;
import static dev.btc.core.slime.SlimeFixtures.keepEverything;
import static dev.btc.core.slime.SlimeFixtures.world;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.infernalsuite.asp.api.world.SlimeChunk;
import com.infernalsuite.asp.api.world.SlimeWorld;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.BinaryTagTypes;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.IntArrayBinaryTag;
import net.kyori.adventure.nbt.ListBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 6.6 - an island model cloned twice gave two worlds whose entities carried the same UUIDs: {@code Bukkit.getEntity(uuid)}
 * and every plugin that indexes entities by UUID then confused the islands. A clone gets its own UUIDs, and what refers to
 * an entity inside the clone (a passenger, a leash, an owner, a block entity that remembers its mobs) follows.
 */
class CloneEntityUuidsTest {

    private static final UUID HORSE = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID RIDER = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID VILLAGER = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID COW = UUID.fromString("00000000-0000-4000-8000-000000000004");
    private static final UUID CAT = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID WOLF = UUID.fromString("00000000-0000-4000-8000-000000000006");
    private static final UUID ZOMBIE_ON_POST = UUID.fromString("00000000-0000-4000-8000-000000000007");
    private static final UUID PLAYER = UUID.fromString("00000000-0000-4000-8000-0000000000aa");

    private static IntArrayBinaryTag uuid(UUID value) {
        long most = value.getMostSignificantBits();
        long least = value.getLeastSignificantBits();
        return IntArrayBinaryTag.intArrayBinaryTag((int) (most >> 32), (int) most, (int) (least >> 32), (int) least);
    }

    private static UUID uuidOf(BinaryTag tag) {
        int[] ints = ((IntArrayBinaryTag) tag).value();
        assertEquals(4, ints.length, "a UUID is four ints");
        return new UUID(((long) ints[0] << 32) | (ints[1] & 0xFFFFFFFFL), ((long) ints[2] << 32) | (ints[3] & 0xFFFFFFFFL));
    }

    private static CompoundBinaryTag.Builder mob(String id, UUID uuid) {
        return CompoundBinaryTag.builder().putString("id", id).put("UUID", uuid(uuid));
    }

    /** Chunk A holds a mount with its rider and a tamed cat; chunk B a villager, a cow led by it and one tied to a post. */
    private static SlimeWorld model() {
        CompoundBinaryTag rider = mob("minecraft:zombie", RIDER).putDouble("Health", 20.0).build();
        CompoundBinaryTag horse = mob("minecraft:horse", HORSE)
            .put("Passengers", ListBinaryTag.listBinaryTag(BinaryTagTypes.COMPOUND, List.of(rider))).build();
        CompoundBinaryTag cat = mob("minecraft:cat", CAT).put("Owner", uuid(VILLAGER)).build(); // the owner is in another chunk
        CompoundBinaryTag wolf = mob("minecraft:wolf", WOLF).put("Owner", uuid(PLAYER)).build(); // a player is not in the world
        CompoundBinaryTag villager = mob("minecraft:villager", VILLAGER).build();
        CompoundBinaryTag cow = mob("minecraft:cow", COW).put("leash", uuid(VILLAGER)).build();
        CompoundBinaryTag zombieOnPost = mob("minecraft:zombie", ZOMBIE_ON_POST)
            .put("leash", IntArrayBinaryTag.intArrayBinaryTag(10, 64, -3)).build(); // a fence post: three ints, a position
        CompoundBinaryTag withoutUuid = entity("minecraft:pig", 10.0);
        CompoundBinaryTag spawner = CompoundBinaryTag.builder().putString("id", "minecraft:trial_spawner")
            .putInt("x", 1).putInt("y", 64).putInt("z", 1)
            .put("current_mobs", ListBinaryTag.listBinaryTag(BinaryTagTypes.INT_ARRAY, List.of(uuid(RIDER), uuid(PLAYER)))).build();
        return world(keepEverything(),
            chunk(0, 0).entities(horse, cat, wolf, withoutUuid).blockEntities(spawner, blockEntity("minecraft:chest", 2, 64, 2)).build(),
            chunk(1, -1).entities(villager, cow, zombieOnPost).build());
    }

    private static CompoundBinaryTag entityByUuid(SlimeWorld world, UUID uuid) {
        for (CompoundBinaryTag found : allEntities(world, true)) {
            if (found.get("UUID") != null && uuidOf(found.get("UUID")).equals(uuid)) return found;
        }
        throw new AssertionError("no entity " + uuid);
    }

    /** Every entity of the world, passengers included, in chunk order. */
    private static List<CompoundBinaryTag> allEntities(SlimeWorld world, boolean withPassengers) {
        List<CompoundBinaryTag> all = new ArrayList<>();
        sortedChunks(world).forEach(chunk -> chunk.getEntities().forEach(entity -> collect(entity, withPassengers, all)));
        return all;
    }

    private static void collect(CompoundBinaryTag entity, boolean withPassengers, List<CompoundBinaryTag> into) {
        into.add(entity);
        if (withPassengers && entity.get("Passengers") instanceof ListBinaryTag passengers) {
            for (BinaryTag passenger : passengers) collect((CompoundBinaryTag) passenger, true, into);
        }
    }

    private static List<SlimeChunk> sortedChunks(SlimeWorld world) {
        return world.getChunkStorage().stream().sorted(Comparator.comparingInt(SlimeChunk::getX).thenComparingInt(SlimeChunk::getZ)).toList();
    }

    private static Set<UUID> entityUuids(SlimeWorld world) {
        Set<UUID> uuids = new HashSet<>();
        for (CompoundBinaryTag entity : allEntities(world, true)) {
            if (entity.get("UUID") != null) assertTrue(uuids.add(uuidOf(entity.get("UUID"))), "a UUID twice in one world");
        }
        return uuids;
    }

    @Test
    @DisplayName("two clones of the same model have no entity UUID in common, with each other or with the model")
    void twoClonesShareNoEntityUuid() {
        SlimeWorld model = model();

        SlimeWorld first = model.clone("island_1");
        SlimeWorld second = model.clone("island_2");

        Set<UUID> inModel = entityUuids(model);
        Set<UUID> inFirst = entityUuids(first);
        Set<UUID> inSecond = entityUuids(second);
        assertEquals(7, inModel.size(), "the model keeps its own UUIDs, passengers included");
        assertEquals(7, inFirst.size(), "no entity is lost or merged in a clone");
        assertEquals(7, inSecond.size());
        assertTrue(java.util.Collections.disjoint(inModel, inFirst), "model and first clone");
        assertTrue(java.util.Collections.disjoint(inModel, inSecond), "model and second clone");
        assertTrue(java.util.Collections.disjoint(inFirst, inSecond), "first and second clone");
        assertEquals(inModel, entityUuids(model), "cloning leaves the model as it was");
    }

    @Test
    @DisplayName("in a clone a passenger, a leash, an owner and a block entity's mobs point at the clone's own entities")
    void referencesInsideTheCloneFollowTheNewUuids() {
        SlimeWorld model = model();
        SlimeWorld clone = model.clone("island_1");

        CompoundBinaryTag horse = entityByUuid(clone, uuidOf(clone.getChunk(0, 0).getEntities().get(0).get("UUID")));
        assertNotEquals(HORSE, uuidOf(horse.get("UUID")));
        CompoundBinaryTag rider = (CompoundBinaryTag) ((ListBinaryTag) horse.get("Passengers")).get(0);
        assertNotEquals(RIDER, uuidOf(rider.get("UUID")), "the passenger has a new UUID too");
        assertNotEquals(uuidOf(horse.get("UUID")), uuidOf(rider.get("UUID")), "and it is not its mount's");

        UUID villager = uuidOf(clone.getChunk(1, -1).getEntities().get(0).get("UUID"));
        assertNotEquals(VILLAGER, villager);
        assertEquals(villager, uuidOf(clone.getChunk(1, -1).getEntities().get(1).get("leash")), "the cow is led by the villager of the clone");
        assertEquals(villager, uuidOf(clone.getChunk(0, 0).getEntities().get(1).get("Owner")), "the cat is owned by the villager of the clone, from another chunk");

        assertArrayEquals(new int[] {10, 64, -3}, ((IntArrayBinaryTag) clone.getChunk(1, -1).getEntities().get(2).get("leash")).value(),
            "a leash to a fence post is a position, not an entity");
        assertEquals(PLAYER, uuidOf(clone.getChunk(0, 0).getEntities().get(2).get("Owner")), "a player is not an entity of the island: unchanged");

        ListBinaryTag mobs = (ListBinaryTag) clone.getChunk(0, 0).getTileEntities().get(0).get("current_mobs");
        assertEquals(uuidOf(rider.get("UUID")), uuidOf(mobs.get(0)), "the trial spawner remembers the rider of the clone");
        assertEquals(PLAYER, uuidOf(mobs.get(1)), "and a player it knows is unchanged");
    }

    @Test
    @DisplayName("apart from UUIDs a clone holds the very data of its model: same entities, same links")
    void aCloneIsTheModelUpToItsUuids() {
        SlimeWorld model = model();
        SlimeWorld clone = model.clone("island_1");

        assertEquals(shape(model), shape(clone));
        assertEquals(StringBinaryTag.stringBinaryTag("minecraft:pig"), clone.getChunk(0, 0).getEntities().get(3).get("id"));
        assertEquals(model.getChunk(0, 0).getEntities().get(3), clone.getChunk(0, 0).getEntities().get(3), "an entity without UUID is untouched");
    }

    /** Entities and block entities with every UUID replaced by the order it first appears in: equal shapes mean equal data and links. */
    private static List<BinaryTag> shape(SlimeWorld world) {
        Map<UUID, String> names = new HashMap<>();
        List<BinaryTag> shape = new ArrayList<>();
        for (SlimeChunk chunk : sortedChunks(world)) {
            chunk.getEntities().forEach(entity -> shape.add(anonymize(entity, names)));
            chunk.getTileEntities().forEach(entity -> shape.add(anonymize(entity, names)));
        }
        return shape;
    }

    private static BinaryTag anonymize(BinaryTag tag, Map<UUID, String> names) {
        if (tag instanceof IntArrayBinaryTag ints && ints.value().length == 4) {
            return StringBinaryTag.stringBinaryTag(names.computeIfAbsent(uuidOf(ints), key -> "uuid-" + names.size()));
        }
        if (tag instanceof CompoundBinaryTag compound) {
            CompoundBinaryTag.Builder rebuilt = CompoundBinaryTag.builder();
            for (String key : compound.keySet()) rebuilt.put(key, anonymize(compound.get(key), names));
            return rebuilt.build();
        }
        if (tag instanceof ListBinaryTag list) {
            List<BinaryTag> elements = new ArrayList<>();
            for (BinaryTag element : list) elements.add(anonymize(element, names));
            return ListBinaryTag.listBinaryTag(elements.isEmpty() ? list.elementType() : elements.get(0).type(), elements);
        }
        return tag;
    }
}
