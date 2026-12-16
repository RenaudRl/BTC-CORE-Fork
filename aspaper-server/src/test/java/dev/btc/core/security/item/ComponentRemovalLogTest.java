package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.component.CustomData;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * 7.12, LOW: the line that says a component was removed was limited to one a second for every type together, so a client
 * spamming one oversized component hid every other removal, the legitimate ones included. Each type now has its own line
 * limit and its own counter, and a summary of what was removed is written once a minute.
 */
@AllFeatures
class ComponentRemovalLogTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long MINUTE = 60 * SECOND;

    @Test
    void a_spam_of_one_type_does_not_hide_another_type() {
        final ComponentRemovalLog log = new ComponentRemovalLog(SECOND, MINUTE);
        assertTrue(log.record("minecraft:custom_data", 1L));
        for (int i = 0; i < 1_000; i++) {
            assertFalse(log.record("minecraft:custom_data", 2L + i), "one line a second for this type");
        }

        assertTrue(log.record("minecraft:lore", 5_000L), "the removal of another type is still written");
    }

    @Test
    void each_type_writes_one_line_a_second() {
        final ComponentRemovalLog log = new ComponentRemovalLog(SECOND, MINUTE);
        assertTrue(log.record("minecraft:custom_data", 10L));
        assertFalse(log.record("minecraft:custom_data", 10L + SECOND / 2));
        assertTrue(log.record("minecraft:custom_data", 10L + SECOND));
    }

    @Test
    void every_removal_is_counted_and_summed_up_once_a_minute() {
        final ComponentRemovalLog log = new ComponentRemovalLog(SECOND, MINUTE);
        for (int i = 0; i < 1_000; i++) {
            log.record("minecraft:custom_data", 1L + i);
        }
        log.record("minecraft:lore", 2_000L);
        assertNull(log.summaryIfDue(3_000L), "not before a minute");

        final String summary = log.summaryIfDue(1L + MINUTE);

        assertEquals(1_000L, log.removals("minecraft:custom_data"));
        assertEquals(1L, log.removals("minecraft:lore"));
        assertNotNull(summary);
        assertTrue(summary.contains("minecraft:custom_data 1000") && summary.contains("minecraft:lore 1"), summary);
        assertNull(log.summaryIfDue(2L + MINUTE), "once a minute");
        assertNull(log.summaryIfDue(3L + 2 * MINUTE), "nothing removed since, nothing to sum up");
        assertEquals(1_000L, log.removals("minecraft:custom_data"), "the counters since the start stay");
    }

    @Test
    void a_component_the_sanitation_removes_is_counted() {
        final RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        final ListTag list = new ListTag();
        for (int i = 0; i < 20_000; i++) {
            list.add(StringTag.valueOf("x"));
        }
        final CompoundTag custom = new CompoundTag();
        custom.put("l", list);
        final long before = ComponentRemovalLog.global().removals("minecraft:custom_data");

        DataComponentPatch.CODEC.encodeStart(ops, DataComponentPatch.builder().set(DataComponents.CUSTOM_DATA, CustomData.of(custom)).build()).getOrThrow();

        assertEquals(before + 1, ComponentRemovalLog.global().removals("minecraft:custom_data"));
    }
}
