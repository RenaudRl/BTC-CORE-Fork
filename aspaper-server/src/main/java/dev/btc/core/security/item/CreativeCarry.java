package dev.btc.core.security.item;

import java.lang.ref.WeakReference;
import java.util.Objects;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * 7.12 Q1C: what the creative handler of one connection remembers. The creative cursor is on the client: taking an item up
 * empties its slot, putting it down sends it again, and an item over the bytes a client may send comes back without what it
 * could not send. The last item a creative packet took out of a slot is remembered, with the tick, the world and the game
 * mode of the taking, and given back only in the same world and mode, within {@link #MAX_AGE_TICKS}: a death, a change of
 * world or of mode, or the inventory closed forgets it, so a restored or rolled back item is not given a second time. The client
 * sends the slots of one click by increasing index: a move to a lower slot puts the item down before it takes it out, so the
 * put down of a skeleton waits {@link #PENDING_PUT_MAX_AGE_TICKS} for the item of the server to come out of another slot.
 * Used on the thread of the player only (the packets of its connection).
 */
public final class CreativeCarry {

    /** How long an item taken out of a slot waits to be put down again: 30 s, a creative move takes one click. */
    public static final int MAX_AGE_TICKS = 600;

    /**
     * How long an item put down without what it could not send waits for the server's item to come out of another slot. The
     * client sends the slots of one click by increasing index, in one go: a move to a lower index puts down before it takes
     * out. One tick more than the same tick, as the packets of one click may be read on both sides of a tick.
     */
    public static final int PENDING_PUT_MAX_AGE_TICKS = 1;

    /**
     * A slot the server keeps against an item that lost a component is shown again to the client at most once in this many
     * ticks (1 s): a packet of a few bytes (a component the persistent codec refuses) would otherwise get the item of the
     * slot, up to the bound going out (about 769 KiB for a bundle of 256 000 nodes), sent again at every packet.
     */
    public static final int RESEND_INTERVAL_TICKS = 20;

    private @Nullable ItemStack taken;
    private int takenFrom = -1;
    private int takenTick;
    private @Nullable WeakReference<Object> takenLevel;
    private @Nullable Object takenMode;

    /**
     * {@code item} was taken out of slot {@code from} by a creative packet at {@code tick}, in {@code level}, in game mode
     * {@code mode}.
     */
    public void take(final ItemStack item, final int from, final int tick, final Object level, final @Nullable Object mode) {
        this.taken = item;
        this.takenFrom = from;
        this.takenTick = tick;
        this.takenLevel = new WeakReference<>(level);
        this.takenMode = mode;
    }

    /** The item waiting to be put down, if it was taken in the same world and mode no more than {@link #MAX_AGE_TICKS} ago. */
    public @Nullable ItemStack carried(final int tick, final Object level, final @Nullable Object mode) {
        if (this.taken == null) {
            return null;
        }
        final int age = tick - this.takenTick;
        if (age < 0 || age > MAX_AGE_TICKS || this.takenLevel == null || this.takenLevel.get() != level || !Objects.equals(this.takenMode, mode)) {
            this.putDown();
            return null;
        }
        return this.taken;
    }

    /**
     * The slot the item waiting to be put down was taken out of. When the server keeps the item of a slot against a skeleton (a
     * heavy paper put into a bundle by the client, which comes back over the bytes and is kept as it was), the item taken up
     * goes back there, if that slot is still empty: the server holds it nowhere else.
     */
    public int takenFrom() {
        return this.taken == null ? -1 : this.takenFrom;
    }

    /** The item was put down: it is not given back again. */
    public void putDown() {
        this.taken = null;
        this.takenFrom = -1;
        this.takenLevel = null;
        this.takenMode = null;
    }

    /** A death, a respawn or the inventory closed: nothing waits any more. */
    public void forget() {
        this.putDown();
        this.pendingDone();
        this.throwDone();
    }

    // ---- an item thrown before it is taken out (Q on a slot) -----------------------------------------------------------

    private @Nullable ItemStack throwSkeleton;
    private @Nullable ItemEntity thrownEntity;
    private @Nullable ItemStack thrownStack;
    private int throwTick;
    private @Nullable WeakReference<Object> throwLevel;
    private @Nullable Object throwMode;

    /**
     * {@code skeleton}, an item that came without what it could not send, was thrown as {@code entity}. Q on a slot sends the
     * throw of the client's copy first, then the slot emptied: if the item of the server the skeleton stands for comes out of a
     * slot within {@link #PENDING_PUT_MAX_AGE_TICKS}, it takes the place of the skeleton on the ground.
     */
    public void waitForTakeOutAfterThrow(final ItemStack skeleton, final ItemEntity entity, final int tick, final Object level, final @Nullable Object mode) {
        this.throwSkeleton = skeleton;
        this.thrownEntity = entity;
        this.thrownStack = entity.getItem();
        this.throwTick = tick;
        this.throwLevel = new WeakReference<>(level);
        this.throwMode = mode;
    }

    /**
     * The entity on the ground that stands for {@code takenOut}, the item of the server a creative packet takes out of a slot,
     * or {@code null}: thrown no more than {@link #PENDING_PUT_MAX_AGE_TICKS} ago in the same world and mode, still there with
     * the skeleton as its item, and the skeleton has the keys of {@code takenOut} (L2). Done with the wait either way.
     */
    public @Nullable ItemEntity thrownBefore(final ItemStack takenOut, final int tick, final Object level, final @Nullable Object mode) {
        final ItemEntity entity = this.thrownEntity;
        final ItemStack skeleton = this.throwSkeleton;
        final ItemStack stack = this.thrownStack;
        final int age = tick - this.throwTick;
        final boolean sameContext = this.throwLevel != null && this.throwLevel.get() == level && Objects.equals(this.throwMode, mode);
        if (entity == null || skeleton == null || age < 0 || age > PENDING_PUT_MAX_AGE_TICKS || !sameContext) {
            this.throwDone();
            return null;
        }
        if (entity.isRemoved() || entity.getItem() != stack || !CreativeSlotGuard.sameButForWhatWasLeftOut(skeleton, takenOut)) {
            return null;
        }
        this.throwDone();
        return entity;
    }

    /** The throw is done, or will never be. */
    public void throwDone() {
        this.throwSkeleton = null;
        this.thrownEntity = null;
        this.thrownStack = null;
        this.throwLevel = null;
        this.throwMode = null;
    }

    // ---- a slot shown again (L3) -----------------------------------------------------------------------------------

    private static final int NEVER = Integer.MIN_VALUE;
    private int @Nullable [] lastResend;

    /** Whether slot {@code slot} (0 to 45) may be shown again at {@code tick}; counts it as shown when it may. */
    public boolean mayResend(final int slot, final int tick) {
        if (slot < 0 || slot > 45) {
            return true;
        }
        if (this.lastResend == null) {
            this.lastResend = new int[46];
            java.util.Arrays.fill(this.lastResend, NEVER);
        }
        final int last = this.lastResend[slot];
        if (last != NEVER && tick - last >= 0 && tick - last < RESEND_INTERVAL_TICKS) {
            return false;
        }
        this.lastResend[slot] = tick;
        return true;
    }

    // ---- an item put down before it is taken out (M2) ------------------------------------------------------------

    private int pendingSlot = -1;
    private @Nullable ItemStack pendingSkeleton;
    private @Nullable ItemStack pendingPlaced;
    private boolean pendingPlacedIsTheServers;
    private int pendingTick;
    private @Nullable WeakReference<Object> pendingLevel;
    private @Nullable Object pendingMode;

    /**
     * {@code skeleton}, an item that came without what it could not send, was sent for {@code slot}, which holds {@code placed}
     * now: the skeleton itself put in an empty slot, or the item of the server the slot kept ({@code placedIsTheServers}).
     */
    public void waitForTakeOut(final int slot, final ItemStack skeleton, final ItemStack placed, final boolean placedIsTheServers,
                               final int tick, final Object level, final @Nullable Object mode) {
        this.pendingSlot = slot;
        this.pendingSkeleton = skeleton;
        this.pendingPlaced = placed;
        this.pendingPlacedIsTheServers = placedIsTheServers;
        this.pendingTick = tick;
        this.pendingLevel = new WeakReference<>(level);
        this.pendingMode = mode;
    }

    /**
     * The slot where {@code takenOut}, the item of the server a creative packet takes out of slot {@code from}, was put down
     * before, or -1: a skeleton of it waits there (same item, the keys that came and those left out), sent in the same world
     * and mode no more than {@link #PENDING_PUT_MAX_AGE_TICKS} ago, and the slot still holds what was {@code placed} then.
     */
    public int putDownBefore(final ItemStack takenOut, final int from, final ItemStack heldThere, final int tick, final Object level,
                             final @Nullable Object mode) {
        if (this.pendingSkeleton == null || this.pendingSlot == from) {
            return -1;
        }
        final int age = tick - this.pendingTick;
        if (age < 0 || age > PENDING_PUT_MAX_AGE_TICKS || this.pendingLevel == null || this.pendingLevel.get() != level
            || !Objects.equals(this.pendingMode, mode)) {
            this.pendingDone();
            return -1;
        }
        if (heldThere != this.pendingPlaced || !CreativeSlotGuard.sameButForWhatWasLeftOut(this.pendingSkeleton, takenOut)) {
            return -1;
        }
        return this.pendingSlot;
    }

    /** The slot {@link #putDownBefore} names, the one of the put down that waits ({@code -1}: none). */
    public int pendingSlot() {
        return this.pendingSkeleton == null ? -1 : this.pendingSlot;
    }

    /** Whether what the waiting slot holds is the item of the server, kept there; else it is the skeleton, to be replaced. */
    public boolean pendingPlacedIsTheServers() {
        return this.pendingPlacedIsTheServers;
    }

    /** The put down is done, or will never be. */
    public void pendingDone() {
        this.pendingSlot = -1;
        this.pendingSkeleton = null;
        this.pendingPlaced = null;
        this.pendingPlacedIsTheServers = false;
        this.pendingLevel = null;
        this.pendingMode = null;
    }
}
