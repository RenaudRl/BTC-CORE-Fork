package dev.btc.core.security.item;

import io.papermc.paper.util.CountingOps;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import java.util.concurrent.atomic.LongAdder;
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
    public static final ItemComponentLimits DEFAULTS = new ItemComponentLimits(32, 16_384L, 65_536L, 262_144L, 65_536, 262_144, 262_144L, 4_194_304L, 262_144);

    /**
     * {@code security.item-components.untrusted-max-item-bytes}: the bytes a client may send for all the components of one item
     * together (7.12). Without it an item weighed up to about 1 MiB of incompressible bytes, each component under its own limit,
     * and a few of them worn made the equipment packet of every viewer larger than a frame.
     */
    public static final int DEFAULT_UNTRUSTED_MAX_ITEM_BYTES = 262_144;

    /**
     * Nothing is bounded but what Paper already bounds (the depth of an NBT tag); {@code enabled: false}. Not measured
     * at all when an item is written, stored or sent; what a client sends is still measured, see {@link #enabled()}.
     */
    public static final ItemComponentLimits UNBOUNDED = new ItemComponentLimits(Tag.MAX_DEPTH, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
        Long.MAX_VALUE, Long.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, false, false);

    private static volatile ItemComponentLimits current = DEFAULTS;

    /** How many components were measured since the start (one per component and per measure): a test reads the work, not the time. */
    private static final LongAdder MEASUREMENTS = new LongAdder();

    private final int maxDepth;
    private final long maxNodesPerComponent;
    private final long maxNodesPerItem;
    private final long maxStringChars;
    private final int untrustedMaxBytes;
    private final int untrustedMaxBookBytes;
    private final long maxNodesPerCarrier;
    private final long maxStringCharsPerCarrier;
    private final int untrustedMaxCarrierBytes;
    private final int untrustedMaxItemBytes;
    private final CountingOps countingOps;
    private final CountingOps carrierCountingOps;
    private final boolean enabled;
    private final boolean measureOnNetworkEncode;

    public ItemComponentLimits(int maxDepth, long maxNodesPerComponent, long maxNodesPerItem, long maxStringChars, int untrustedMaxBytes, int untrustedMaxBookBytes,
        long maxNodesPerCarrier, long maxStringCharsPerCarrier, int untrustedMaxCarrierBytes) {
        this(maxDepth, maxNodesPerComponent, maxNodesPerItem, maxStringChars, untrustedMaxBytes, untrustedMaxBookBytes, maxNodesPerCarrier, maxStringCharsPerCarrier,
            untrustedMaxCarrierBytes, true, true);
    }

    public ItemComponentLimits(int maxDepth, long maxNodesPerComponent, long maxNodesPerItem, long maxStringChars, int untrustedMaxBytes, int untrustedMaxBookBytes,
        long maxNodesPerCarrier, long maxStringCharsPerCarrier, int untrustedMaxCarrierBytes, boolean enabled, boolean measureOnNetworkEncode) {
        this(maxDepth, maxNodesPerComponent, maxNodesPerItem, maxStringChars, untrustedMaxBytes, untrustedMaxBookBytes, maxNodesPerCarrier, maxStringCharsPerCarrier,
            untrustedMaxCarrierBytes, DEFAULT_UNTRUSTED_MAX_ITEM_BYTES, enabled, measureOnNetworkEncode);
    }

    public ItemComponentLimits(int maxDepth, long maxNodesPerComponent, long maxNodesPerItem, long maxStringChars, int untrustedMaxBytes, int untrustedMaxBookBytes,
        long maxNodesPerCarrier, long maxStringCharsPerCarrier, int untrustedMaxCarrierBytes, int untrustedMaxItemBytes, boolean enabled, boolean measureOnNetworkEncode) {
        this.untrustedMaxItemBytes = untrustedMaxItemBytes;
        this.enabled = enabled;
        this.measureOnNetworkEncode = measureOnNetworkEncode;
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

    /** Called once for every component measured, wherever. */
    public static void recordMeasurement() {
        MEASUREMENTS.increment();
    }

    /** How many components were measured since the start. */
    public static long measurements() {
        return MEASUREMENTS.sum();
    }

    /**
     * {@code false} when {@code security.item-components.enabled} is false: nothing that the server writes (storage,
     * network) or reads from storage is measured. What a client sends is still read as before: duplicate components and
     * their number are refused, and a component that cannot be measured (the persistent codec refuses it) is removed.
     */
    public boolean enabled() {
        return this.enabled;
    }

    /** {@code security.item-components.measure-on-network-encode}: whether an item is measured when it is sent to a client. */
    public boolean measureOnNetworkEncode() {
        return this.measureOnNetworkEncode;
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

    /** Bytes a client may send for all the components of one item together, carriers included. */
    public int untrustedMaxItemBytes() {
        return this.untrustedMaxItemBytes;
    }

    /**
     * The components whose value holds whole items: the box, the bundle, the crossbow, the item that stays when one is used
     * (use_remainder: its item goes through the codec that bounds each of its components, as a box's), and the data of a block
     * entity (a chest picked with its content). The raw tags of an entity (entity_data, bucket_entity_data) are not nested
     * items and keep the budget of an ordinary component. All the carriers of one item together share one carrier budget
     * (nodes, string characters and, from a client, bytes), so holding several of them does not multiply it.
     * What they weigh is the weight of the items inside, and a box, a bundle or a
     * crossbow reads each of those items with this same codec, so each of their components is bounded on its own;
     * the data of a block entity keeps the items as raw tags, only its limit as a whole bounds them. A carrier gets
     * a limit of its own instead of the one of a component, and is not added to the total of the item.
     */
    public static boolean isCarrier(DataComponentType<?> type) {
        return type == DataComponents.CONTAINER || type == DataComponents.BUNDLE_CONTENTS
            || type == DataComponents.CHARGED_PROJECTILES || type == DataComponents.BLOCK_ENTITY_DATA
            || type == DataComponents.USE_REMAINDER;
    }

    /** The counter that measures the value of a component of that type ({@code null}: a type the registry does not know). */
    public CountingOps countingOps(@Nullable DataComponentType<?> type) {
        return type != null && isCarrier(type) ? this.carrierCountingOps : this.countingOps;
    }
}