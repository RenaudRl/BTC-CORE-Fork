package dev.btc.core.security.item;

import io.papermc.paper.util.CountingOps;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import org.jspecify.annotations.Nullable;

/**
 * What the codecs of the components of an item may be asked to do (btccore.yml {@code security.item-components}).
 * One shared instance, replaced as a whole when the configuration is read, so a codec that reads it twice in a
 * row sees one set of numbers. Scissors-ASP 3090705722, GPL-3.0: its numbers are constants (1024 nodes per
 * component, 4096 per item); here they are keys, and the defaults leave room for what the content of BTC
 * stores, a shulker box holding items with a long lore weighs several thousand nodes.
 */
public final class ItemComponentLimits {

    /** The numbers a server starts with, and the defaults of the keys. */
    public static final ItemComponentLimits DEFAULTS = new ItemComponentLimits(32, 16_384L, 65_536L, 262_144L, 65_536, 262_144, 262_144L, 4_194_304L, 1_048_576);

    /** Nothing is bounded but what Paper already bounds (the depth of an NBT tag); {@code enabled: false}. */
    public static final ItemComponentLimits UNBOUNDED = new ItemComponentLimits(Tag.MAX_DEPTH, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
        Long.MAX_VALUE, Long.MAX_VALUE, Integer.MAX_VALUE);

    private static volatile ItemComponentLimits current = DEFAULTS;

    private final int maxDepth;
    private final long maxNodesPerComponent;
    private final long maxNodesPerItem;
    private final long maxStringChars;
    private final int untrustedMaxBytes;
    private final int untrustedMaxBookBytes;
    private final long maxNodesPerCarrier;
    private final long maxStringCharsPerCarrier;
    private final int untrustedMaxCarrierBytes;
    private final CountingOps countingOps;
    private final CountingOps carrierCountingOps;

    public ItemComponentLimits(int maxDepth, long maxNodesPerComponent, long maxNodesPerItem, long maxStringChars, int untrustedMaxBytes, int untrustedMaxBookBytes,
        long maxNodesPerCarrier, long maxStringCharsPerCarrier, int untrustedMaxCarrierBytes) {
        this.maxDepth = maxDepth;
        this.maxNodesPerComponent = maxNodesPerComponent;
        this.maxNodesPerItem = maxNodesPerItem;
        this.maxStringChars = maxStringChars;
        this.untrustedMaxBytes = untrustedMaxBytes;
        this.untrustedMaxBookBytes = untrustedMaxBookBytes;
        this.maxNodesPerCarrier = maxNodesPerCarrier;
        this.maxStringCharsPerCarrier = maxStringCharsPerCarrier;
        this.untrustedMaxCarrierBytes = untrustedMaxCarrierBytes;
        this.countingOps = new CountingOps(maxDepth, maxNodesPerComponent, maxStringChars);
        this.carrierCountingOps = new CountingOps(maxDepth, maxNodesPerCarrier, maxStringCharsPerCarrier);
    }

    public static ItemComponentLimits current() {
        return current;
    }

    public static void configure(ItemComponentLimits limits) {
        current = limits;
    }

    /** Levels of nesting of the value of one component. */
    public int maxDepth() {
        return this.maxDepth;
    }

    /** Nodes (every value, every key, every element of a list) of the value of one component. */
    public long maxNodesPerComponent() {
        return this.maxNodesPerComponent;
    }

    /** Nodes of all the components of one item together. */
    public long maxNodesPerItem() {
        return this.maxNodesPerItem;
    }

    /** Characters of the strings of one component, and of all the components of one item together. */
    public long maxStringChars() {
        return this.maxStringChars;
    }

    /** Bytes a client may send for one component of an item, before the codec of the component runs. */
    public int untrustedMaxBytes() {
        return this.untrustedMaxBytes;
    }

    /** The same for the two book components, whose weight is strings and not collections. */
    public int untrustedMaxBookBytes() {
        return this.untrustedMaxBookBytes;
    }

    /** The counter that measures a value against {@link #maxDepth}, {@link #maxNodesPerComponent} and {@link #maxStringChars}. */
    public CountingOps countingOps() {
        return this.countingOps;
    }

    /** Nodes of one carrier component, see {@link #isCarrier}. */
    public long maxNodesPerCarrier() {
        return this.maxNodesPerCarrier;
    }

    /** Characters of the strings of one carrier component. */
    public long maxStringCharsPerCarrier() {
        return this.maxStringCharsPerCarrier;
    }

    /** Bytes a client may send for one carrier component. */
    public int untrustedMaxCarrierBytes() {
        return this.untrustedMaxCarrierBytes;
    }

    /**
     * The components whose value holds whole items: the box, the bundle, the crossbow, and the data of a block entity
     * (a chest picked with its content). What they weigh is the weight of the items inside, and a box, a bundle or a
     * crossbow reads each of those items with this same codec, so each of their components is bounded on its own;
     * the data of a block entity keeps the items as raw tags, only its limit as a whole bounds them. A carrier gets
     * a limit of its own instead of the one of a component, and is not added to the total of the item.
     */
    public static boolean isCarrier(DataComponentType<?> type) {
        return type == DataComponents.CONTAINER || type == DataComponents.BUNDLE_CONTENTS
            || type == DataComponents.CHARGED_PROJECTILES || type == DataComponents.BLOCK_ENTITY_DATA;
    }

    /** The counter that measures the value of a component of that type ({@code null}: a type the registry does not know). */
    public CountingOps countingOps(@Nullable DataComponentType<?> type) {
        return type != null && isCarrier(type) ? this.carrierCountingOps : this.countingOps;
    }
}