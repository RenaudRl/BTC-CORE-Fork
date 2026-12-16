package dev.btc.core.security.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.component.WritableBookContent;
import org.bukkit.support.RegistryHelper;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Scissors-ASP b00fecccd2 (7.3): the codec of a component that holds items is cached, and the cache wraps what the
 * codec throws in an UncheckedExecutionException. The budget of the component is exceeded by throwing a
 * DecoderException; wrapped, it was not recognised as the budget, so the whole item failed to save or to send and
 * the player was thrown out of the server (a shulker box with two thick books did it).
 */
@AllFeatures
class CachedComponentBudgetTest {

    private ItemComponentLimits before;

    @BeforeEach
    void aSmallBudgetForTheCarriers() {
        this.before = ItemComponentLimits.current();
        // The books fit in a component of their own (72 000 characters), the two of them in the box do not.
        ItemComponentLimits.configure(new ItemComponentLimits(32, 16_384L, 65_536L, 262_144L, 65_536, 262_144, 262_144L, 100_000L, 1_048_576));
    }

    @AfterEach
    void theConfiguredBudgetBack() {
        ItemComponentLimits.configure(this.before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"container", "bundle", "projectiles"})
    void a_carrier_over_its_budget_is_removed_when_the_item_is_written_and_the_item_stays(String carrier) {
        ItemStack item = carrier(carrier, 72);
        DataComponentType<?> type = contentsType(carrier);
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        // Twice, against the same object: the first call loads the cached codec, the second one reads it.
        for (int attempt = 0; attempt < 2; attempt++) {
            Tag saved = ItemStack.CODEC.encodeStart(ops, item).getOrThrow();
            ItemStack loaded = ItemStack.CODEC.parse(ops, saved).getOrThrow();

            assertFalse(loaded.isEmpty());
            assertEquals(7, loaded.get(DataComponents.REPAIR_COST));
            assertFalse(loaded.hasNonDefault(type), "the carrier over its budget must be removed");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"container", "bundle", "projectiles"})
    void a_carrier_under_its_budget_is_kept(String carrier) {
        ItemStack item = carrier(carrier, 1);
        RegistryOps<Tag> ops = RegistryHelper.registryAccess().createSerializationContext(NbtOps.INSTANCE);

        Tag saved = ItemStack.CODEC.encodeStart(ops, item).getOrThrow();

        assertTrue(ItemStack.matches(item, ItemStack.CODEC.parse(ops, saved).getOrThrow()));
    }

    private static DataComponentType<?> contentsType(String carrier) {
        return switch (carrier) {
            case "container" -> DataComponents.CONTAINER;
            case "bundle" -> DataComponents.BUNDLE_CONTENTS;
            default -> DataComponents.CHARGED_PROJECTILES;
        };
    }

    private static ItemStack carrier(String carrier, int pages) {
        ItemStack book = new ItemStack(Items.WRITABLE_BOOK);
        book.set(DataComponents.WRITABLE_BOOK_CONTENT, new WritableBookContent(
            Collections.nCopies(pages, Filterable.passThrough("x".repeat(1000)))));
        List<ItemStack> books = List.of(book, book.copy());
        List<ItemStackTemplate> templates = books.stream().map(ItemStackTemplate::fromNonEmptyStack).toList();
        ItemStack item;
        switch (carrier) {
            case "container" -> {
                item = new ItemStack(Items.SHULKER_BOX);
                item.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(books));
            }
            case "bundle" -> {
                item = new ItemStack(Items.BUNDLE);
                item.set(DataComponents.BUNDLE_CONTENTS, new BundleContents(templates));
            }
            default -> {
                item = new ItemStack(Items.CROSSBOW);
                item.set(DataComponents.CHARGED_PROJECTILES, new ChargedProjectiles(templates));
            }
        }
        item.set(DataComponents.REPAIR_COST, 7);
        return item;
    }
}
