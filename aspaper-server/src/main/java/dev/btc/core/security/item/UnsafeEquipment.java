package dev.btc.core.security.item;

import com.mojang.logging.LogUtils;
import dev.btc.core.config.BTCCoreConfig;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.enchantment.effects.AllOf;
import net.minecraft.world.item.enchantment.effects.EnchantmentAttributeEffect;
import net.minecraft.world.item.enchantment.effects.EnchantmentLocationBasedEffect;
import net.minecraft.world.item.equipment.Equippable;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * What a player may hold in the slots of its equipment, and the data that hides in them: attribute modifiers that are not
 * finite, items equippable in the slots of animals (body, saddle) that no screen shows, a camera overlay of a resource
 * pack. From Scissors-ASP efac43ca5e (Telesphoreo, GPL-3.0), {@code UnsafeEquipment}; the two restrictions that can
 * touch content are btccore.yml keys, {@code security.unsafe-equipment.*}. Not finite amounts are always refused.
 */
public final class UnsafeEquipment {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final AtomicLong NEXT_WARNING = new AtomicLong();
    private static final ThreadLocal<long[]> SANITATION_REVISION = ThreadLocal.withInitial(() -> new long[1]);
    private static final Identifier PUMPKIN_OVERLAY = Identifier.withDefaultNamespace("misc/pumpkinblur");

    private UnsafeEquipment() {
    }

    /** Whether a player has this slot: with {@code block-animal-slots: false} every slot, as in vanilla. */
    public static boolean isPlayerSlot(EquipmentSlot slot) {
        if (!BTCCoreConfig.unsafeEquipmentBlockAnimalSlots) {
            return true;
        }
        return switch (slot) {
            case MAINHAND, OFFHAND, HEAD, CHEST, LEGS, FEET -> true;
            default -> false;
        };
    }

    /** Whether the camera overlay is allowed: with {@code restrict-camera-overlays: false} every overlay, the pumpkin only otherwise. */
    public static boolean isSafeOverlay(EquipmentSlot slot, Identifier overlay) {
        return !BTCCoreConfig.unsafeEquipmentRestrictCameraOverlays || slot == EquipmentSlot.HEAD && PUMPKIN_OVERLAY.equals(overlay);
    }

    /** Counts what the constructors of the components removed on this thread, so a decode knows that it changed an item. */
    public static long sanitationRevision() {
        return SANITATION_REVISION.get()[0];
    }

    public static void removed(String reason) {
        ++SANITATION_REVISION.get()[0];
        warn(reason);
    }

    public static Equippable restrictPlayerTargets(Equippable equipment) {
        if (isPlayerSlot(equipment.slot())) return equipment;
        var allowed = equipment.allowedEntities();
        // Bootstrap tags cannot be enumerated. Both codecs repeat this restriction when they write bound data.
        if (allowed.isPresent() && (!allowed.get().isBound() || !allowed.get().contains(EntityTypes.PLAYER.builtInRegistryHolder()))) return equipment;
        // Every entity but a player is the same list of some 150 types at every send of the item: made once, until the registry has another size.
        Optional<HolderSet<EntityType<?>>> safe = Optional.of(allowed.isPresent()
            ? HolderSet.direct(allowed.get().stream().filter(type -> type.value() != EntityTypes.PLAYER).toList())
            : allEntitiesButPlayers());
        removed("Removed player target from animal equipment slot " + equipment.slot().getSerializedName());
        return new Equippable(equipment.slot(), equipment.equipSound(), equipment.assetId(), equipment.cameraOverlay(), safe,
            equipment.dispensable(), equipment.swappable(), equipment.damageOnHurt(), equipment.equipOnInteract(), equipment.canBeSheared(), equipment.shearingSound());
    }

    private static volatile @Nullable HolderSet<EntityType<?>> allEntitiesButPlayers;

    private static HolderSet<EntityType<?>> allEntitiesButPlayers() {
        final HolderSet<EntityType<?>> known = allEntitiesButPlayers;
        if (known != null && known.size() == BuiltInRegistries.ENTITY_TYPE.size() - 1) {
            return known;
        }
        final HolderSet<EntityType<?>> built = HolderSet.direct(BuiltInRegistries.ENTITY_TYPE.listElements().filter(type -> type.value() != EntityTypes.PLAYER).toList());
        allEntitiesButPlayers = built; // a race builds it twice and keeps one: both are the same set
        return built;
    }

    /** One line in five minutes, whatever the number of items that are cleaned: a client can send them every tick. */
    public static void warn(String message) {
        long now = Util.getMillis();
        long next = NEXT_WARNING.get();
        if (now >= next && NEXT_WARNING.compareAndSet(next, now + 300_000L)) {
            LOGGER.warn("{}; suppressing further unsafe-equipment warnings for five minutes", message);
        }
    }

    public static void restoreAttributeEffect(EnchantmentLocationBasedEffect effect, int level, EquipmentSlot slot, LivingEntity entity) {
        if (effect instanceof EnchantmentAttributeEffect attribute) {
            var instance = entity.getAttributes().getInstance(attribute.attribute());
            if (instance != null) instance.addOrUpdateTransientModifier(attribute.getModifier(level, slot));
        } else if (effect instanceof AllOf.LocationBasedEffects group) {
            for (var child : group.effects()) restoreAttributeEffect(child, level, slot, entity);
        }
    }
}
