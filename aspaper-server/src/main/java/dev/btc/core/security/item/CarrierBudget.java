package dev.btc.core.security.item;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * 7.12: a carrier the server builds from what players put in it (a bundle, the shulker box item made when a placed box is
 * broken) could go over the budget of a carrier, each item inside within the limits; the next save removed the whole carrier,
 * with the items of every player who had put something in it. The server now refuses the insertion that would take a bundle
 * over the budget, and drops on the ground the content of a box that would not fit in its item.
 */
public final class CarrierBudget {

    private static final Logger LOGGER = LogUtils.getLogger();

    private CarrierBudget() {
    }

    /**
     * Whether {@code value} stays within the budget of its component ({@link ItemComponentLimits#countingOps(DataComponentType)}),
     * so a save keeps it. {@code access} {@code null}: the registries of the running server; without a server, or with the
     * limits off, it fits.
     */
    public static <T> boolean fits(final @Nullable RegistryAccess access, final DataComponentType<T> type, final T value) {
        if (!ItemComponentLimits.current().enabled()) {
            return true;
        }
        RegistryAccess registries = access;
        if (registries == null) {
            final MinecraftServer server = MinecraftServer.getServer();
            if (server == null) {
                return true;
            }
            registries = server.registryAccess();
        }
        return DataComponentPatch.withinBudget(registries, type, value);
    }

    /**
     * {@code drops} with every shulker box (any item with a container) whose content is over the budget of a carrier dropped
     * empty, its content next to it: stored as one item, the content would be removed at the next save. {@code drops}
     * itself when nothing is over.
     */
    public static List<ItemStack> spillOverBudget(final List<ItemStack> drops, final RegistryAccess access) {
        if (!ItemComponentLimits.current().enabled()) {
            return drops;
        }
        List<ItemStack> spilled = null;
        for (int i = 0; i < drops.size(); i++) {
            final ItemStack drop = drops.get(i);
            final ItemContainerContents contents = drop.isEmpty() ? null : drop.get(DataComponents.CONTAINER);
            if (contents == null || contents.equals(ItemContainerContents.EMPTY) || fits(access, DataComponents.CONTAINER, contents)) {
                if (spilled != null) {
                    spilled.add(drop);
                }
                continue;
            }
            if (spilled == null) {
                spilled = new ArrayList<>(drops.subList(0, i));
            }
            final ItemStack empty = drop.copy();
            empty.set(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
            spilled.add(empty);
            final int before = spilled.size();
            contents.nonEmptyItemCopyStream().forEach(spilled::add);
            LOGGER.warn("A {} over the budget of a carrier is dropped empty, its {} stacks on the ground next to it: as one item, its content "
                + "would be removed at the next save", drop.getItem(), spilled.size() - before);
        }
        return spilled == null ? drops : spilled;
    }
}
