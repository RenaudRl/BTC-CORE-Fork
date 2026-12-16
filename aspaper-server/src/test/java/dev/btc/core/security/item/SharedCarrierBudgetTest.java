package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import org.bukkit.support.RegistryHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * 7.12, MEDIUM: a carrier shared between players (a bundle kept in a shared chest, a placed shulker box) could be filled by one
 * of them, with items each within the limits, until the carrier was over its budget; at the next save the whole carrier was
 * removed, and the items of the others with it, with only a line in the console. Now an insertion into a bundle that would
 * take it over the budget is refused, a shulker box broken over the budget drops its content on the ground, and a carrier
 * removed from an item the server built is written to btc-quarantine/ before it is gone.
 */
class SharedCarrierBudgetTest {

    private final ItemComponentLimits before = ItemComponentLimits.current();
    private MockedStatic<MinecraftServer> server;

    @BeforeAll
    static void registries() {
        ClientWire.setUpRegistriesAndItemSanitizer();
    }

    @BeforeEach
    void smallCarrierBudget() {
        // 1 000 nodes for the carriers: two sticks of 200 keys (about 410 nodes each) fit, a third one does not
        ItemComponentLimits.configure(new ItemComponentLimits(32, 5_000L, 100_000L, 1_000_000L, 65_536, 262_144, 1_000L, 4_194_304L, 262_144));
        final MinecraftServer running = mock(MinecraftServer.class);
        when(running.registryAccess()).thenReturn(RegistryHelper.registryAccess().freeze());
        this.server = mockStatic(MinecraftServer.class);
        this.server.when(MinecraftServer::getServer).thenReturn(running);
    }

    @AfterEach
    void restore() {
        this.server.close();
        ItemComponentLimits.configure(this.before);
    }

    private static ItemStack stick(final String tag) {
        final CompoundTag custom = new CompoundTag();
        for (int i = 0; i < 200; i++) {
            custom.putString(tag + i, "v");
        }
        final ItemStack stick = new ItemStack(Items.STICK, 2);
        stick.set(DataComponents.CUSTOM_DATA, CustomData.of(custom));
        return stick;
    }

    @Test
    void an_insertion_that_takes_a_bundle_over_the_budget_is_refused() {
        final BundleContents.Mutable bundle = new BundleContents.Mutable();
        assertEquals(2, bundle.tryInsert(stick("a")));
        assertEquals(2, bundle.tryInsert(stick("b")), "two fit");

        final ItemStack third = stick("c");
        final int inserted = bundle.tryInsert(third);

        assertEquals(0, inserted, "the third would take the bundle over the budget of a carrier, it would be removed at the next save");
        assertEquals(2, third.getCount(), "the item stays where it was");
        assertEquals(2, bundle.toImmutable().size());
    }

    @Test
    void a_shulker_box_over_the_budget_drops_its_content_instead_of_losing_it() {
        final ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(stick("a"), stick("b"), stick("c"))));

        final List<ItemStack> drops = CarrierBudget.spillOverBudget(new ArrayList<>(List.of(box)), RegistryHelper.registryAccess());

        assertEquals(4, drops.size(), "the box and its three stacks: " + drops);
        assertEquals(Items.SHULKER_BOX, drops.getFirst().getItem());
        assertEquals(ItemContainerContents.EMPTY, drops.getFirst().get(DataComponents.CONTAINER), "the box is dropped empty");
        for (int i = 1; i < 4; i++) {
            assertEquals(Items.STICK, drops.get(i).getItem());
            assertEquals(2, drops.get(i).getCount());
        }
    }

    @Test
    void a_shulker_box_under_the_budget_is_dropped_as_it_is() {
        final ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(stick("a"), stick("b"))));
        final List<ItemStack> original = new ArrayList<>(List.of(box));

        final List<ItemStack> drops = CarrierBudget.spillOverBudget(original, RegistryHelper.registryAccess());

        assertEquals(1, drops.size());
        assertTrue(ItemStack.matches(box, drops.getFirst()));
    }

    @Test
    void a_carrier_removed_from_an_item_the_server_built_is_quarantined() throws Exception {
        final RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        final String marker = "quarantined" + System.nanoTime() + "_";
        final DataComponentPatch heavy = DataComponentPatch.builder()
            .set(DataComponents.BUNDLE_CONTENTS, new BundleContents(List.of(ItemStackTemplate.fromStack(stick(marker + "a")),
                ItemStackTemplate.fromStack(stick(marker + "b")), ItemStackTemplate.fromStack(stick(marker + "c")))))
            .build();

        final CompoundTag stored = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, heavy).getOrThrow();

        assertNull(stored.get("minecraft:bundle_contents"), "removed when stored, as before");
        assertTrue(ItemQuarantine.awaitIdle(10_000L));
        assertTrue(quarantined(marker + "c199"), "the removed bundle is written to " + ItemQuarantine.directory().toAbsolutePath());
    }

    @Test
    void a_carrier_removed_when_an_item_is_read_back_is_quarantined() throws Exception {
        final RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        final String marker = "readback" + System.nanoTime() + "_";
        final ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(stick(marker + "a"), stick(marker + "b"), stick(marker + "c"))));
        ItemComponentLimits.configure(ItemComponentLimits.DEFAULTS);
        final CompoundTag stored = (CompoundTag) DataComponentPatch.CODEC.encodeStart(ops, box.getComponentsPatch()).getOrThrow();
        smallCarrierBudgetOnly();

        final DataComponentPatch read = DataComponentPatch.CODEC.parse(ops, stored).getOrThrow();

        assertNull(read.get(DataComponentMap.EMPTY, DataComponents.CONTAINER));
        assertTrue(ItemQuarantine.awaitIdle(10_000L));
        assertTrue(quarantined(marker + "b17"));
    }

    private static void smallCarrierBudgetOnly() {
        ItemComponentLimits.configure(new ItemComponentLimits(32, 5_000L, 100_000L, 1_000_000L, 65_536, 262_144, 1_000L, 4_194_304L, 262_144));
    }

    private static boolean quarantined(final String text) throws Exception {
        final Path directory = ItemQuarantine.directory();
        if (!Files.isDirectory(directory)) {
            return false;
        }
        try (Stream<Path> files = Files.list(directory)) {
            for (final Path file : files.toList()) {
                assertFalse(file.getFileName().toString().contains(" "), "a file name without spaces: " + file);
                if (Files.readString(file, StandardCharsets.UTF_8).contains(text)) {
                    return true;
                }
            }
        }
        return false;
    }
}
