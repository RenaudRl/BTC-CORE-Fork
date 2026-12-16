package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * Scissors-ASP bef020abcd (7.5): the damage type of an item (an old client restores {@code out_of_world} from the
 * backup of ViaBackwards) is the type of the damage its holder deals. A type of the tag
 * {@code bypasses_invulnerability} made an ordinary hit pass the invulnerability of a player in creative mode. An item
 * does not keep such a type, wherever it is read, and the damage source of an item never uses one.
 */
@AllFeatures
class ItemDamageTypeTest {
    private static Holder<DamageType> damageType(ResourceKey<DamageType> key) {
        return RegistryHelper.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(key);
    }

    private static ItemStack swordWith(ResourceKey<DamageType> key) {
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.set(DataComponents.DAMAGE_TYPE, damageType(key));
        return sword;
    }

    @Test
    void the_types_of_the_report_are_in_the_tag_of_the_types_that_bypass_invulnerability() {
        assertTrue(damageType(DamageTypes.FELL_OUT_OF_WORLD).is(DamageTypeTags.BYPASSES_INVULNERABILITY));
        assertTrue(damageType(DamageTypes.GENERIC_KILL).is(DamageTypeTags.BYPASSES_INVULNERABILITY));
        assertFalse(damageType(DamageTypes.PLAYER_ATTACK).is(DamageTypeTags.BYPASSES_INVULNERABILITY));
    }

    @Test
    void a_creative_item_with_a_type_that_bypasses_invulnerability_loses_it() {
        for (ResourceKey<DamageType> key : List.of(DamageTypes.FELL_OUT_OF_WORLD, DamageTypes.GENERIC_KILL)) {
            ItemStack sent = swordWith(key);

            ItemStack kept = ItemStack.sanitizeCreativeItem(sent);

            assertNull(kept.get(DataComponents.DAMAGE_TYPE), key.identifier() + " must not stay on an item");
            assertNotNull(sent.get(DataComponents.DAMAGE_TYPE), "the item of the client is not modified in place");
        }
    }

    @Test
    void a_safe_type_is_kept_as_it_is() {
        ItemStack sent = swordWith(DamageTypes.PLAYER_ATTACK);

        assertSame(sent, ItemStack.sanitizeCreativeItem(sent));
        assertTrue(sent.get(DataComponents.DAMAGE_TYPE).is(DamageTypes.PLAYER_ATTACK));
    }

    @Test
    void the_default_type_of_an_item_is_restored_instead_of_a_type_that_bypasses_invulnerability() {
        ItemStack spear = new ItemStack(Items.WOODEN_SPEAR);
        spear.set(DataComponents.DAMAGE_TYPE, damageType(DamageTypes.FELL_OUT_OF_WORLD));

        ItemStack kept = ItemStack.sanitizeCreativeItem(spear);

        assertNotNull(kept.get(DataComponents.DAMAGE_TYPE), "a spear deals the damage of a spear");
        assertTrue(kept.get(DataComponents.DAMAGE_TYPE).is(DamageTypes.SPEAR));
    }

    @Test
    void the_damage_source_of_an_item_never_uses_a_type_that_bypasses_invulnerability() {
        LivingEntity attacker = mock(LivingEntity.class);
        when(attacker.createDamageSource()).thenReturn(new DamageSource(damageType(DamageTypes.PLAYER_ATTACK)));
        ItemStack unsanitized = swordWith(DamageTypes.FELL_OUT_OF_WORLD); // built by a plugin, it never crossed a sanitation

        DamageSource source = unsanitized.getDamageSource(attacker);

        assertFalse(source.is(DamageTypeTags.BYPASSES_INVULNERABILITY));
    }

    @Test
    void the_items_that_a_bundle_holds_lose_the_type_too() {
        ItemStack bundle = new ItemStack(Items.BUNDLE);
        bundle.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(
            net.minecraft.world.item.ItemStackTemplate.fromNonEmptyStack(swordWith(DamageTypes.GENERIC_KILL)))));

        ItemStack kept = ItemStack.sanitizeCreativeItem(bundle);

        assertNull(kept.get(DataComponents.BUNDLE_CONTENTS).items().getFirst().get(DataComponents.DAMAGE_TYPE));
    }

    @Test
    void an_item_read_from_storage_loses_the_type() {
        CompoundTag components = new CompoundTag();
        components.putString("minecraft:damage_type", "minecraft:out_of_world");
        CompoundTag item = new CompoundTag();
        item.putString("id", "minecraft:diamond_sword");
        item.putInt("count", 1);
        item.put("components", components);

        ItemStack stack = ItemStack.CODEC.parse(ops(), item).getOrThrow();

        assertNull(stack.get(DataComponents.DAMAGE_TYPE));
    }

    private static RegistryOps<Tag> ops() {
        return RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
    }
}
