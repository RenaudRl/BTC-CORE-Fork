package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.btc.core.config.BTCCoreConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import org.bukkit.craftbukkit.entity.CraftLivingEntity;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Scissors-ASP 8394233615 (7.5): a splash potion with an instant health effect of amplifier 125. The game computes the
 * healing as {@code 4 << amplifier}, a shift whose distance Java reduces to five bits: 4 << 125 is -2147483648, and
 * the splash path handed that negative amount to {@code heal}, which took the hit points away and killed players,
 * those in creative mode too. The arithmetic is fixed whatever the configuration says; the cap of the amplifier of the
 * custom instant effects of an item is {@code security.instant-potions.max-amplifier}.
 */
@AllFeatures
class InstantPotionAmplifierTest {
    private static final int OVERFLOWING = 125;

    private int maxAmplifier;

    @BeforeEach
    void aServerThatSetACapOfFour() {
        this.maxAmplifier = BTCCoreConfig.instantPotionMaxAmplifier; // what the code starts with, the default of the key
        BTCCoreConfig.instantPotionMaxAmplifier = 4;
    }

    /** 7.11: the overflow is a bug and is fixed without a key; a cap changes what content can do, so it is off until an admin sets it. */
    @Test
    void the_default_of_the_key_is_no_cap_in_the_code() {
        assertEquals(BTCCoreConfig.INSTANT_POTION_AMPLIFIER_NO_CAP, this.maxAmplifier);
    }

    @Test
    void the_default_of_the_key_is_no_cap_in_the_shipped_yml() throws java.io.IOException {
        try (java.io.InputStream yml = BTCCoreConfig.class.getResourceAsStream("/btccore.yml")) {
            String text = new String(yml.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            java.util.regex.Matcher key = java.util.regex.Pattern.compile("(?m)^ +max-amplifier: +(\\d+)").matcher(text);

            assertTrue(key.find(), "the key is in the file");
            assertEquals("255", key.group(1));
        }
    }

    @AfterEach
    void theConfiguredCapBack() {
        BTCCoreConfig.instantPotionMaxAmplifier = this.maxAmplifier;
    }

    // ---- the arithmetic (no key) -------------------------------------------------------------------------------

    private static LivingEntity target() {
        LivingEntity mob = mock(LivingEntity.class);
        DamageSources sources = mock(DamageSources.class);
        when(sources.magic()).thenReturn(mock(DamageSource.class));
        when(mob.damageSources()).thenReturn(sources);
        when(mob.getBukkitEntity()).thenReturn(mock(CraftLivingEntity.class));
        return mob;
    }

    private static float healed(LivingEntity mob) {
        ArgumentCaptor<Float> amount = ArgumentCaptor.forClass(Float.class);
        verify(mob).heal(amount.capture(), eq(EntityRegainHealthEvent.RegainReason.MAGIC));
        return amount.getValue();
    }

    private static float hurt(LivingEntity mob, ServerLevel level) {
        ArgumentCaptor<Float> amount = ArgumentCaptor.forClass(Float.class);
        verify(mob).hurtServer(eq(level), any(DamageSource.class), amount.capture());
        return amount.getValue();
    }

    @Test
    void a_splash_of_instant_health_that_overflows_the_shift_never_takes_hit_points_away() {
        LivingEntity mob = target();

        MobEffects.INSTANT_HEALTH.value().applyInstantaneousEffect(mock(ServerLevel.class), null, null, mob, OVERFLOWING, 1.0);

        assertTrue(healed(mob) > 0, "4 << 125 is negative: the healing must not be");
    }

    @Test
    void the_tick_of_instant_health_that_overflows_heals() {
        LivingEntity mob = target();

        MobEffects.INSTANT_HEALTH.value().applyEffectTick(mock(ServerLevel.class), mob, OVERFLOWING);

        assertTrue(healed(mob) > 0, "the tick path cut the negative amount to zero: it healed nothing");
    }

    @Test
    void instant_damage_that_overflows_the_shift_is_not_negative() {
        ServerLevel level = mock(ServerLevel.class);
        LivingEntity mob = target();

        MobEffects.INSTANT_DAMAGE.value().applyEffectTick(level, mob, OVERFLOWING);

        assertTrue(hurt(mob, level) > 0, "6 << 125 is negative: the damage must not be");
    }

    @Test
    void the_amounts_of_the_levels_of_the_game_do_not_change() {
        LivingEntity mob = target();
        ServerLevel level = mock(ServerLevel.class);

        MobEffects.INSTANT_HEALTH.value().applyInstantaneousEffect(level, null, null, mob, 1, 1.0);
        MobEffects.INSTANT_DAMAGE.value().applyInstantaneousEffect(level, null, null, mob, 1, 0.5);

        assertEquals(8.0F, healed(mob), "instant health II heals 4 << 1");
        assertEquals(6.0F, hurt(mob, level), "instant damage II, scaled by a half, deals (6 << 1) / 2");
    }

    // ---- the cap of the amplifier (key) ------------------------------------------------------------------------

    private static ItemStack splash(MobEffectInstance... effects) {
        ItemStack stack = new ItemStack(Items.SPLASH_POTION);
        stack.set(DataComponents.POTION_CONTENTS, new PotionContents(Optional.empty(), Optional.empty(), List.of(effects), Optional.empty()));
        return stack;
    }

    private static List<Integer> amplifiersOf(PotionContents contents) {
        List<Integer> amplifiers = new ArrayList<>();
        contents.getAllEffects().forEach(effect -> amplifiers.add(effect.getAmplifier()));
        return amplifiers;
    }

    @Test
    void the_custom_instant_effects_of_a_potion_are_never_exposed_above_the_cap() {
        PotionContents contents = new PotionContents(Optional.empty(), Optional.empty(), List.of(
            new MobEffectInstance(MobEffects.INSTANT_HEALTH, 1, OVERFLOWING),
            new MobEffectInstance(MobEffects.INSTANT_DAMAGE, 1, OVERFLOWING)), Optional.empty());

        assertEquals(List.of(4, 4), amplifiersOf(contents));
        List<Integer> applied = new ArrayList<>();
        contents.forEachEffect(effect -> applied.add(effect.getAmplifier()), 1.0F);
        assertEquals(List.of(4, 4), applied);
    }

    @Test
    void the_other_effects_and_the_levels_under_the_cap_are_left_alone() {
        MobEffectInstance speed = new MobEffectInstance(MobEffects.SPEED, 600, OVERFLOWING);
        MobEffectInstance health = new MobEffectInstance(MobEffects.INSTANT_HEALTH, 1, 4);
        PotionContents contents = new PotionContents(Optional.empty(), Optional.empty(), List.of(speed, health), Optional.empty());

        assertSame(contents, contents.sanitizeUnsafeEffects(), "nothing to cut: the same record");
        assertEquals(List.of(OVERFLOWING, 4), amplifiersOf(contents));
    }

    @Test
    void the_cap_keeps_the_duration_and_the_flags_of_the_effect() {
        MobEffectInstance effect = new MobEffectInstance(MobEffects.INSTANT_DAMAGE, 7, OVERFLOWING, true, false, false);

        MobEffectInstance cut = new PotionContents(Optional.empty(), Optional.empty(), List.of(effect), Optional.empty())
            .sanitizeUnsafeEffects().customEffects().getFirst();

        assertEquals(4, cut.getAmplifier());
        assertEquals(7, cut.getDuration());
        assertTrue(cut.isAmbient());
        assertEquals(false, cut.isVisible());
        assertEquals(false, cut.showIcon());
    }

    @Test
    void with_no_cap_the_amplifier_stays() {
        BTCCoreConfig.instantPotionMaxAmplifier = BTCCoreConfig.INSTANT_POTION_AMPLIFIER_NO_CAP;
        PotionContents contents = new PotionContents(Optional.empty(), Optional.empty(),
            List.of(new MobEffectInstance(MobEffects.INSTANT_HEALTH, 1, OVERFLOWING)), Optional.empty());

        assertSame(contents, contents.sanitizeUnsafeEffects());
        assertEquals(List.of(OVERFLOWING), amplifiersOf(contents));
    }

    @Test
    void a_splash_potion_sent_from_the_creative_inventory_comes_out_capped() {
        ItemStack sent = splash(new MobEffectInstance(MobEffects.INSTANT_HEALTH, 1, OVERFLOWING));

        ItemStack kept = ItemStack.sanitizeCreativeItem(sent);

        assertEquals(List.of(4), amplifiersOf(kept.get(DataComponents.POTION_CONTENTS)));
        assertEquals(OVERFLOWING, sent.get(DataComponents.POTION_CONTENTS).customEffects().getFirst().getAmplifier(),
            "the item of the client is not modified in place");
    }

    @Test
    void a_splash_potion_read_from_storage_comes_out_capped() {
        CompoundTag effect = new CompoundTag();
        effect.putString("id", "minecraft:instant_health");
        effect.putInt("amplifier", OVERFLOWING);
        effect.putInt("duration", 1);
        ListTag effects = new ListTag();
        effects.add(effect);
        CompoundTag contents = new CompoundTag();
        contents.put("custom_effects", effects);
        CompoundTag components = new CompoundTag();
        components.put("minecraft:potion_contents", contents);
        CompoundTag item = new CompoundTag();
        item.putString("id", "minecraft:splash_potion");
        item.putInt("count", 1);
        item.put("components", components);

        ItemStack stack = ItemStack.CODEC.parse(ops(), item).getOrThrow();

        assertEquals(List.of(4), amplifiersOf(stack.get(DataComponents.POTION_CONTENTS)));
    }

    private static RegistryOps<Tag> ops() {
        return RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
    }
}
