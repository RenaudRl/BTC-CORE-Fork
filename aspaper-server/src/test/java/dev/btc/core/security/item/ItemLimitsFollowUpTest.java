package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.equipment.Equippable;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/** 7.11, the LOW findings of the review of 7.1 to 7.4 and 7.10 that are code (the creative resend is in OversizedStackTest). */
@AllFeatures
class ItemLimitsFollowUpTest {

    // ---- carriers: only the components whose value is bounded item by item ---------------------------------------

    /** The raw tags of an entity are not nested items: they keep the budget of an ordinary component, or a mob would carry a carrier's worth. */
    @Test
    void use_remainder_is_a_carrier_and_the_raw_entity_data_are_not() {
        assertTrue(ItemComponentLimits.isCarrier(DataComponents.USE_REMAINDER), "its item goes through the codec that bounds each component");
        assertFalse(ItemComponentLimits.isCarrier(DataComponents.ENTITY_DATA));
        assertFalse(ItemComponentLimits.isCarrier(DataComponents.BUCKET_ENTITY_DATA));
    }

    @Test
    void a_bucket_entity_that_weighs_more_than_a_component_is_removed_like_any_component() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ListTag inventory = new ListTag();
        for (int i = 0; i < 20_000; i++) { // above the 16 384 nodes of a component
            inventory.add(IntTag.valueOf(i));
        }
        CompoundTag entity = new CompoundTag();
        entity.put("Items", inventory);
        CompoundTag components = new CompoundTag();
        components.put("minecraft:bucket_entity_data", entity);

        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, components).getOrThrow();

        assertNull(decoded.get(DataComponentMap.EMPTY, DataComponents.BUCKET_ENTITY_DATA), "the entity of a bucket does not get the budget of a carrier");
    }
    // ---- a slot that was already invalid is not emptied when another slot is clamped ------------------------------

    @Test
    void a_slot_that_create_refuses_stays_when_another_slot_of_the_box_is_brought_back_to_its_maximum() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        // Slot 0: a sword that is stackable, which ItemStackTemplate.create() refuses ("cannot be both damageable and stackable").
        // Slot 1: 64 swords, above the maximum of a sword.
        ItemContainerContents contents = ItemContainerContents.CODEC.parse(ops, slots(
            slot(0, "minecraft:diamond_sword", 1, stackableComponents()),
            slot(1, "minecraft:diamond_sword", 64, new CompoundTag())
        )).getOrThrow();
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, contents);

        ItemStack sanitized = ItemStack.sanitizeNestedItems(shulker);

        List<Optional<ItemStackTemplate>> after = sanitized.get(DataComponents.CONTAINER).items;
        assertEquals(2, after.size());
        assertTrue(after.get(0).isPresent(), "the slot that was invalid before is not emptied by the clamp of its neighbour");
        assertEquals(5, after.get(0).get().components().get(DataComponentMap.EMPTY, DataComponents.MAX_STACK_SIZE));
        assertEquals(1, after.get(1).orElseThrow().count(), "the oversized slot is brought back to its maximum");
    }

    private static CompoundTag stackableComponents() {
        CompoundTag components = new CompoundTag();
        components.putInt("minecraft:max_stack_size", 5);
        return components;
    }

    private static CompoundTag slot(int index, String id, int count, CompoundTag components) {
        CompoundTag item = new CompoundTag();
        item.putString("id", id);
        item.putInt("count", count);
        item.put("components", components);
        CompoundTag slot = new CompoundTag();
        slot.putInt("slot", index);
        slot.put("item", item);
        return slot;
    }

    private static ListTag slots(CompoundTag... entries) {
        ListTag list = new ListTag();
        for (CompoundTag entry : entries) {
            list.add(entry);
        }
        return list;
    }

    // ---- the list of the entity types an animal item is equippable by is not rebuilt at every send ---------------

    @Test
    void the_entity_types_of_an_animal_equippable_are_one_set_and_not_rebuilt_every_time() {
        Equippable animal = Equippable.builder(EquipmentSlot.BODY).build();

        HolderSet<EntityType<?>> first = UnsafeEquipment.restrictPlayerTargets(animal).allowedEntities().orElseThrow();
        HolderSet<EntityType<?>> second = UnsafeEquipment.restrictPlayerTargets(animal).allowedEntities().orElseThrow();

        assertSame(first, second);
        assertTrue(first.stream().noneMatch(type -> type.value() == EntityTypes.PLAYER), "a player is not among them");
        assertTrue(first.stream().anyMatch(type -> type.value() == EntityTypes.HORSE), "the animals are");
    }

    @Test
    void the_set_follows_the_registry_if_its_size_changes() {
        Equippable animal = Equippable.builder(EquipmentSlot.BODY).build();

        HolderSet<EntityType<?>> set = UnsafeEquipment.restrictPlayerTargets(animal).allowedEntities().orElseThrow();

        assertEquals(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.size() - 1, set.size());
    }
}
