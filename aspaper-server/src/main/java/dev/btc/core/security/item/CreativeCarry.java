package dev.btc.core.security.item;

import java.lang.ref.WeakReference;
import java.util.Objects;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * 7.12 Q1C: what the creative handler of one connection remembers. The creative cursor is on the client: taking an item up
 * empties its slot, putting it down sends it again, and an item over the bytes a client may send comes back without what it
 * could not send. The last item a creative packet took out of a slot is remembered, with the tick, the world and the game
 * mode of the taking, and given back only in the same world and mode, within {@link #MAX_AGE_TICKS}: a death, a change of
 * world or of mode, or the inventory closed forgets it, so a restored or rolled back item is not given a second time.
 * Used on the thread of the player only (the packets of its connection).
 */
public final class CreativeCarry {

    /** How long an item taken out of a slot waits to be put down again: 30 s, a creative move takes one click. */
    public static final int MAX_AGE_TICKS = 600;

    private @Nullable ItemStack taken;
    private int takenTick;
    private @Nullable WeakReference<Object> takenLevel;
    private @Nullable Object takenMode;

    /** {@code item} was taken out of a slot by a creative packet at {@code tick}, in {@code level}, in game mode {@code mode}. */
    public void take(final ItemStack item, final int tick, final Object level, final @Nullable Object mode) {
        this.taken = item;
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
            this.forget();
            return null;
        }
        return this.taken;
    }

    /** The item was put down: it is not given back again. */
    public void putDown() {
        this.taken = null;
        this.takenLevel = null;
        this.takenMode = null;
    }

    /** A death, a respawn or the inventory closed: nothing waits any more. */
    public void forget() {
        this.putDown();
    }
}
