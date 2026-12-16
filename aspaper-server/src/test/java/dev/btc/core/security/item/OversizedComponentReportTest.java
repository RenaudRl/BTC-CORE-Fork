package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 7.11 (HIGH, the report): when the components of an item together are over the total of the item, the heaviest one goes,
 * not the last in the order of the map; and the line of the console says which item, which component, how heavy, and whose.
 */
@AllFeatures
class OversizedComponentReportTest {

    private static final String LOGGER_NAME = "net.minecraft.core.component.DataComponentPatch";

    private ItemComponentLimits before;
    private Capture capture;
    private Logger logger;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        this.before = ItemComponentLimits.current();
        // 5 000 nodes for one component, 1 200 for all of an item: a 400-key custom_data (801 nodes) and 500 model strings (about 505) cannot both stay.
        ItemComponentLimits.configure(new ItemComponentLimits(32, 5_000L, 1_200L, 1_000_000L, 65_536, 262_144, 262_144L, 4_194_304L, 1_048_576));
        this.capture = new Capture();
        this.capture.start();
        this.logger = (Logger) LogManager.getLogger(LOGGER_NAME);
        this.logger.addAppender(this.capture);
        resetWarningRateLimit();
    }

    @AfterEach
    void tearDown() throws ReflectiveOperationException {
        this.logger.removeAppender(this.capture);
        this.capture.stop();
        ItemComponentLimits.configure(this.before);
        resetWarningRateLimit();
    }

    @Test
    void the_heaviest_component_goes_whatever_the_order_of_the_map_at_the_persistent_encode() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        DataComponentPatch heavyFirst = DataComponentPatch.builder().set(DataComponents.CUSTOM_DATA, heavyCustomData()).set(DataComponents.CUSTOM_MODEL_DATA, lightModelData()).build();
        DataComponentPatch lightFirst = DataComponentPatch.builder().set(DataComponents.CUSTOM_MODEL_DATA, lightModelData()).set(DataComponents.CUSTOM_DATA, heavyCustomData()).build();

        for (DataComponentPatch input : List.of(heavyFirst, lightFirst)) {
            CompoundTag encoded = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, input).getOrThrow();

            assertTrue(encoded.get("minecraft:custom_data") == null, "the heavier component (custom_data) is the one that goes");
            assertNotNull(encoded.get("minecraft:custom_model_data"), "the lighter one stays");
        }
    }

    @Test
    void the_heaviest_component_goes_at_the_persistent_decode_too() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        CompoundTag components = new CompoundTag();
        components.put("minecraft:custom_data", heavyCustomData().copyTag());
        components.put("minecraft:custom_model_data", CustomModelData.CODEC.encodeStart(ops, lightModelData()).getOrThrow());

        DataComponentPatch decoded = DataComponentPatch.CODEC.parse(ops, components).getOrThrow();

        assertTrue(decoded.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_DATA) == null, "the heavier component (custom_data) is the one that goes");
        assertNotNull(decoded.get(DataComponentMap.EMPTY, DataComponents.CUSTOM_MODEL_DATA), "the lighter one stays");
    }

    @Test
    void the_line_names_the_item_the_component_its_weight_and_the_holder() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ItemStack stack = new ItemStack(Items.DIAMOND_SWORD);
        stack.set(DataComponents.CUSTOM_DATA, heavyCustomData());
        stack.set(DataComponents.CUSTOM_MODEL_DATA, lightModelData());
        Object previous = ItemSanitationContext.enterHolder("backpack of test-player");
        try {
            ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        } finally {
            ItemSanitationContext.exitHolder(previous);
        }

        assertEquals(1, this.capture.lines.size(), "one line, once a second at most: " + this.capture.lines);
        String line = this.capture.lines.getFirst();
        assertTrue(line.contains("minecraft:custom_data"), line);
        assertTrue(line.contains("minecraft:diamond_sword"), "the item: " + line);
        assertTrue(line.matches(".*\\b8\\d\\d nodes.*"), "the measured weight (about 801 nodes): " + line);
        assertTrue(line.contains("backpack of test-player"), "the holder: " + line);
    }

    @Test
    void a_holder_chosen_by_a_client_cannot_forge_a_second_line_of_the_log() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ItemStack stack = new ItemStack(Items.DIAMOND_SWORD);
        stack.set(DataComponents.CUSTOM_DATA, heavyCustomData());
        stack.set(DataComponents.CUSTOM_MODEL_DATA, lightModelData());
        Object previous = ItemSanitationContext.enterHolder("Steve\n[12:00:00 ERROR]: forged line\u001b[31m");
        try {
            ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();
        } finally {
            ItemSanitationContext.exitHolder(previous);
        }

        assertEquals(1, this.capture.lines.size(), this.capture.lines.toString());
        String line = this.capture.lines.getFirst();
        assertTrue(line.chars().noneMatch(Character::isISOControl), "no control character in the line: " + line);
        assertTrue(line.contains("Steve?[12:00:00 ERROR]: forged line?"), line);
    }

    @Test
    void the_context_is_given_back_after_a_codec_so_a_later_line_does_not_name_a_stale_item() {
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        ItemStack stack = new ItemStack(Items.DIAMOND_SWORD);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(new CompoundTag()));

        ItemStack.CODEC.encodeStart(ops, stack).getOrThrow();

        assertEquals("<unknown>", ItemSanitationContext.describeItem());
        assertTrue(ItemSanitationContext.describeHolder() == null);
    }

    private static CustomData heavyCustomData() {
        CompoundTag tag = new CompoundTag();
        for (int i = 0; i < 400; i++) {
            tag.putString("key_" + i, "v" + i);
        }
        return CustomData.of(tag);
    }

    private static CustomModelData lightModelData() {
        List<String> strings = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            strings.add("s" + i);
        }
        return new CustomModelData(List.of(), List.of(), strings, List.of());
    }

    private static void resetWarningRateLimit() throws ReflectiveOperationException {
        Field field = DataComponentPatch.class.getDeclaredField("NEXT_OVERSIZED_WARNING_NANOS");
        field.setAccessible(true);
        ((AtomicLong) field.get(null)).set(0L);
    }

    /** The formatted lines the logger of the codec writes. */
    private static final class Capture extends AbstractAppender implements Appender {
        final List<String> lines = new CopyOnWriteArrayList<>();

        Capture() {
            super("oversized-component-capture", null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(final LogEvent event) {
            this.lines.add(event.getMessage().getFormattedMessage());
        }
    }
}
