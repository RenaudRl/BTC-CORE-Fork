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
 * mode of the taking, and given back only in the same world and mode, within {@link #MAX_AGE_TICKS}. The server holds it
 * nowhere else: when it leaves the memory without being given back (a death, a change of world or of mode, the inventory
 * closed, the age, the connection ended, another item taken), it goes to the {@link Rescue}, never forgotten. The order of the
 * packets a client sends after a cancelled throw, an echo or a resend (a slot emptied twice) is not modelled further: the rescue
 * is the net under them. The client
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

    /** Why an item taken out of a slot leaves the memory without being given back. */
    public enum Release {
        /** Another item was taken out of a slot. */
        REPLACED,
        /** Not put down within {@link #MAX_AGE_TICKS}. */
        EXPIRED,
        /** The inventory was closed. */
        CLOSED,
        /** The game mode is about to change. */
        MODE_CHANGED,
        /** The connection ends. */
        DISCONNECTED,
        /** The player is in another world or mode than at the taking: its inventory may not be the one the item came from. */
        CONTEXT_CHANGED,
        /** The player died: its inventory was dropped or kept as at the death. */
        DIED
    }

    /**
     * Where an item taken out of a slot goes when it leaves the memory without being given back: the server holds it nowhere else
     * (the client only ever had a copy without what it could not send), so it is never forgotten.
     */
    @FunctionalInterface
    public interface Rescue {
        /**
         * Gives {@code item} back (a free slot, or the quarantine); {@code false} when it cannot now (no free slot, the quarantine
         * limited): it waits here and is tried again. {@code retry}: an item that waited already (known to be given back).
         * {@code last}: the connection ends, there is no later.
         */
        boolean rescue(ItemStack item, Release why, boolean retry, boolean last);
    }

    private final Rescue rescue;
    /** Items let go that could not be given back yet; the server holds them nowhere else, so they wait here, never dropped. */
    private final java.util.ArrayDeque<Waiting> waiting = new java.util.ArrayDeque<>();

    /**
     * An item that waits, with the world (weakly), the game mode and the death generation of its taking: given back in a slot
     * only in that same context, else it goes to the quarantine only ({@link Release#CONTEXT_CHANGED}), never to the inventory
     * of another mode, world or life.
     */
    private record Waiting(ItemStack item, Release why, @Nullable WeakReference<Object> level, @Nullable Object mode, int generation) {

        private boolean takenIn(final Object currentLevel, final @Nullable Object currentMode, final int currentGeneration) {
            return this.level != null && this.level.get() == currentLevel && Objects.equals(this.mode, currentMode) && this.generation == currentGeneration;
        }

        private Waiting contextChanged() {
            return this.why == Release.CONTEXT_CHANGED ? this : new Waiting(this.item, Release.CONTEXT_CHANGED, this.level, this.mode, this.generation);
        }
    }

    /** Counts the deaths: an item taken before a death is never given back in a slot after it. */
    private int deathGeneration;

    public CreativeCarry(final Rescue rescue) {
        this.rescue = Objects.requireNonNull(rescue, "rescue");
    }

    /**
     * Tries again to give back the items that wait (every tick of the connection; {@code last}: the connection ends), the player
     * being in {@code level} and game mode {@code mode} now: an item taken in another context goes to the quarantine only.
     */
    public void retryWaiting(final Object level, final @Nullable Object mode, final boolean last) {
        for (int left = this.waiting.size(); left > 0; left--) {
            Waiting next = this.waiting.poll();
            if (!next.takenIn(level, mode, this.deathGeneration)) {
                next = next.contextChanged();
            }
            if (!this.rescue.rescue(next.item(), next.why(), true, last)) {
                this.waiting.add(next);
            }
        }
    }

    // The items that wait out of the context they were taken in go to the quarantine only, whatever comes after
    private void markWaitingContextChanged(final @Nullable Object level, final @Nullable Object mode, final boolean all) {
        for (int left = this.waiting.size(); left > 0; left--) {
            final Waiting next = this.waiting.poll();
            this.waiting.add(all || !next.takenIn(level, mode, this.deathGeneration) ? next.contextChanged() : next);
        }
    }

    /** The items still waiting to be given back. */
    public java.util.List<ItemStack> waitingItems() {
        return this.waiting.stream().map(Waiting::item).toList();
    }

    // ---- the quarantine of one connection, a few items a minute ----------------------------------------------------------

    private long quarantineWindowStart = Long.MIN_VALUE;
    private int quarantinedInWindow;
    private boolean quarantineLimitWarned;

    /**
     * Whether an item may be written to the quarantine at {@code nowMillis}: at most {@code perMinute} in a minute, so a client
     * whose inventory is full cannot get files written in a loop. Counts it when it may.
     */
    public boolean mayQuarantine(final long nowMillis, final int perMinute) {
        if (this.quarantineWindowStart == Long.MIN_VALUE || nowMillis - this.quarantineWindowStart >= 60_000L || nowMillis < this.quarantineWindowStart) {
            this.quarantineWindowStart = nowMillis;
            this.quarantinedInWindow = 0;
            this.quarantineLimitWarned = false;
        }
        if (this.quarantinedInWindow >= perMinute) {
            return false;
        }
        this.quarantinedInWindow++;
        return true;
    }

    /** Whether the limit of the quarantine is to be written in the log: once in a window. */
    public boolean warnQuarantineLimited() {
        if (this.quarantineLimitWarned) {
            return false;
        }
        this.quarantineLimitWarned = true;
        return true;
    }

    private @Nullable ItemStack taken;
    private int takenFrom = -1;
    private int takenTick;
    private @Nullable WeakReference<Object> takenLevel;
    private @Nullable Object takenMode;

    /**
     * {@code item} was taken out of slot {@code from} by a creative packet at {@code tick}, in {@code level}, in game mode
     * {@code mode}. An item still waiting is let go first ({@link Release#REPLACED}); the rescue only gives back an item the
     * client could not send whole.
     */
    public void take(final ItemStack item, final int from, final int tick, final Object level, final @Nullable Object mode) {
        this.release(Release.REPLACED);
        this.taken = item;
        this.takenFrom = from;
        this.takenTick = tick;
        this.takenLevel = new WeakReference<>(level);
        this.takenMode = mode;
    }

    /** The item waiting to be put down, if it was taken in the same world and mode no more than {@link #MAX_AGE_TICKS} ago. */
    public @Nullable ItemStack carried(final int tick, final Object level, final @Nullable Object mode) {
        this.expire(tick, level, mode);
        return this.taken;
    }

    /**
     * Rescues the item waiting to be put down if it is older than {@link #MAX_AGE_TICKS} at {@code tick}, or was taken in
     * another world or mode. Called on every tick of the connection, so the age is kept without a packet.
     */
    public void expire(final int tick, final Object level, final @Nullable Object mode) {
        this.markWaitingContextChanged(level, mode, false);
        if (this.taken == null) {
            return;
        }
        final int age = tick - this.takenTick;
        if (this.takenLevel == null || this.takenLevel.get() != level || !Objects.equals(this.takenMode, mode)) {
            this.release(Release.CONTEXT_CHANGED);
        } else if (age < 0 || age > MAX_AGE_TICKS) {
            this.release(Release.EXPIRED);
        }
    }

    /** The item waiting to be put down leaves the memory without being given back: it is rescued, once. */
    private void release(final Release why) {
        final ItemStack item = this.taken;
        final WeakReference<Object> level = this.takenLevel;
        final Object mode = this.takenMode;
        this.putDown();
        if (item != null && !item.isEmpty() && !this.rescue.rescue(item, why, false, why == Release.DISCONNECTED)) {
            this.waiting.add(new Waiting(item, why, level, mode, this.deathGeneration));
        }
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

    /**
     * A death, a respawn, a change of mode, the inventory closed or the connection ended: nothing waits any more, and the item
     * waiting to be put down is rescued ({@code why}), never forgotten. The player is in {@code level} and game mode
     * {@code mode} now. After a change of mode or a death, what waits goes to the quarantine only.
     */
    public void forget(final Release why, final Object level, final @Nullable Object mode) {
        this.release(why);
        if (why == Release.MODE_CHANGED || why == Release.DIED) {
            this.markWaitingContextChanged(level, mode, true);
        }
        if (why == Release.DIED) {
            this.deathGeneration++;
        }
        if (why == Release.DISCONNECTED) {
            this.retryWaiting(level, mode, true);
        }
        this.pendingDone();
        this.throwDone();
        this.cancelledThrowDone();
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

    // ---- a throw that did not happen (a plugin cancelled the drop, or the limiter of drops held it back) -------------------

    /**
     * What the throw that did not happen gave back to the inventory: the slot ({@code -1}: nothing seen) and the item put there,
     * and the skeleton thrown, of which that item is a copy.
     */
    public record CancelledThrow(int returnedSlot, @Nullable ItemStack returned, ItemStack skeleton, boolean copyPutBack) {
    }

    private boolean cancelledCopyPutBack;

    private @Nullable ItemStack cancelledSkeleton;
    private int cancelledReturnedSlot = -1;
    private @Nullable ItemStack cancelledReturned;
    private int cancelledTick;
    private @Nullable WeakReference<Object> cancelledLevel;
    private @Nullable Object cancelledMode;

    /**
     * The throw of {@code skeleton}, an item that came without what it could not send, did not happen: a plugin cancelled the
     * drop (Paper then put a copy of it in slot {@code returnedSlot}, as {@code returned}; -1 when nowhere), or the limiter of
     * drops held it back ({@code copyPutBack} false: nothing was put back). Q on a slot sends the throw first, then the slot
     * emptied: if the item of the server the skeleton stands for comes out of a slot within {@link #PENDING_PUT_MAX_AGE_TICKS},
     * it stays there.
     */
    public void throwCancelled(final ItemStack skeleton, final boolean copyPutBack, final int returnedSlot, final @Nullable ItemStack returned,
                               final int tick, final Object level, final @Nullable Object mode) {
        this.cancelledSkeleton = skeleton;
        this.cancelledCopyPutBack = copyPutBack;
        this.cancelledReturnedSlot = returned == null ? -1 : returnedSlot;
        this.cancelledReturned = returned;
        this.cancelledTick = tick;
        this.cancelledLevel = new WeakReference<>(level);
        this.cancelledMode = mode;
    }

    /**
     * The throw that did not happen of a skeleton of {@code takenOut}, the item of the server a creative packet takes out of a
     * slot, or {@code null}: no more than {@link #PENDING_PUT_MAX_AGE_TICKS} ago, in the same world and mode, and the skeleton
     * has the keys of {@code takenOut} (L2). Done with the wait once it matches, or once it is too old.
     */
    public @Nullable CancelledThrow cancelledThrowBefore(final ItemStack takenOut, final int tick, final Object level, final @Nullable Object mode) {
        final ItemStack skeleton = this.cancelledSkeleton;
        if (skeleton == null) {
            return null;
        }
        final int age = tick - this.cancelledTick;
        if (age < 0 || age > PENDING_PUT_MAX_AGE_TICKS || this.cancelledLevel == null || this.cancelledLevel.get() != level
            || !Objects.equals(this.cancelledMode, mode)) {
            this.cancelledThrowDone();
            return null;
        }
        if (!CreativeSlotGuard.sameButForWhatWasLeftOut(skeleton, takenOut)) {
            return null;
        }
        final CancelledThrow cancelled = new CancelledThrow(this.cancelledReturnedSlot, this.cancelledReturned, skeleton, this.cancelledCopyPutBack);
        this.cancelledThrowDone();
        return cancelled;
    }

    /** The throw that did not happen is settled, or will never be. */
    public void cancelledThrowDone() {
        this.cancelledSkeleton = null;
        this.cancelledCopyPutBack = false;
        this.cancelledReturnedSlot = -1;
        this.cancelledReturned = null;
        this.cancelledLevel = null;
        this.cancelledMode = null;
    }

    // ---- the slots shown again, one budget for the connection (L3) -------------------------------------------------------

    /**
     * The bytes a second, and at most in the bucket, of the creative slots the server shows again of itself:
     * {@code security.item-components.creative-resend-bytes-per-second}. A packet of a few bytes could get a bundle of 769 KiB
     * sent back, on every slot, and a move down and up every tick: one budget per connection bounds them all together.
     */
    public static int resendBytesPerSecond() {
        return dev.btc.core.config.BTCCoreConfig.itemComponentsCreativeResendBytesPerSecond;
    }

    private long resendTokens;
    private int resendRefillTick;
    private boolean resendStarted;
    private long resendSlots; // bit n: slot n waits to be shown again
    private boolean pendingShown; // the slot the put down waits in was shown to the client since

    /** Slot {@code slot} (0 to 45) is to be shown again to the client, as the server holds it then, when the budget allows. */
    public void markResend(final int slot) {
        if (slot >= 0 && slot <= 45) {
            this.resendSlots |= 1L << slot;
        }
    }

    /** Slot {@code slot} need not be shown again: the client already shows what the server holds there. */
    public void cancelResend(final int slot) {
        if (slot >= 0 && slot <= 45) {
            this.resendSlots &= ~(1L << slot);
        }
    }

    /**
     * The next slot waiting to be shown again at {@code tick}, or -1. The slot of a put down still waiting for the item of the
     * server to come out is not shown yet: the take out may make it needless, and the client would see a state about to change.
     */
    public int nextResend(final int tick) {
        long slots = this.resendSlots;
        if (this.pendingSkeleton != null && this.pendingSlot >= 0 && this.pendingSlot <= 45) {
            final int age = tick - this.pendingTick;
            if (age >= 0 && age <= PENDING_PUT_MAX_AGE_TICKS) {
                slots &= ~(1L << this.pendingSlot);
            }
        }
        return slots == 0L ? -1 : Long.numberOfTrailingZeros(slots);
    }

    /**
     * Whether something may be sent at {@code tick}: the bucket refills by the budget of a second over 20 ticks, up to the
     * budget of a second, and is open while it is not empty (a last item may take it below zero; it is paid back first).
     */
    public boolean mayResend(final int tick) {
        final long perSecond = resendBytesPerSecond();
        if (!this.resendStarted) {
            this.resendStarted = true;
            this.resendTokens = perSecond;
        } else if (tick > this.resendRefillTick) {
            this.resendTokens = Math.min(perSecond, this.resendTokens + (tick - this.resendRefillTick) * perSecond / 20);
        }
        this.resendRefillTick = Math.max(this.resendRefillTick, tick);
        return this.resendTokens > 0;
    }

    /** Slot {@code slot} was shown again, {@code bytes} long. */
    public void resent(final int slot, final int bytes) {
        this.resendTokens -= Math.max(0, bytes);
        this.cancelResend(slot);
        if (slot == this.pendingSlot) {
            this.pendingShown = true;
        }
    }

    /** Whether the slot the put down waits in was shown to the client since the skeleton came (then the client sees the skeleton or the kept item there). */
    public boolean pendingShown() {
        return this.pendingShown;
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
        this.pendingShown = false;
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
        this.pendingShown = false;
        this.pendingSkeleton = null;
        this.pendingPlaced = null;
        this.pendingPlacedIsTheServers = false;
        this.pendingLevel = null;
        this.pendingMode = null;
    }
}
