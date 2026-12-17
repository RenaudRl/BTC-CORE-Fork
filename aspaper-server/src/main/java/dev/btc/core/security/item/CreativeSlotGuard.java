package dev.btc.core.security.item;

import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMaps;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * 7.12 Q1C (grand banc 17.4): what the creative handler does with an item a client sent when a component of it was left out at
 * the decode, over the bytes a client may send. The bound going out is in nodes: the server sends a bundle of 256 000 nodes
 * (769 KiB) whole, a creative client sends its slots back as it got them, and the bundle came back without its 16 papers and
 * replaced the one of the server. Now an item that lost a component at the decode never destroys the item of the server; and
 * since the creative cursor is on the client (taking an item up empties its slot, putting it down sends it again), the last
 * item a creative packet took out of a slot is given back when it comes back without what it could not send. What a client
 * builds itself is still left without the component that is over the bound: only an item the server held comes back whole.
 */
public final class CreativeSlotGuard {

    private CreativeSlotGuard() {
    }

    /** What the handler does with the item. */
    public enum Outcome {
        /** Nothing was left out, or nothing of the server is at stake: the item that came is used, as before. */
        SENT,
        /** The item of the slot came back without what it could not send: the server keeps its own, the client already has it. */
        KEEP,
        /** Another item that lost a component would replace the item of the slot: the server keeps its own and shows it again. */
        KEEP_AND_RESEND,
        /** The item a creative packet took out of a slot before came back without what it could not send: the server gives back its own. */
        CARRIED
    }

    /**
     * {@code sent}: the item read from the packet; {@code held}: the item of the slot on the server ({@code EMPTY} for a drop);
     * {@code carried}: the last item a creative packet took out of a slot of this player, {@code null} when none is waiting.
     */
    public static Outcome decide(final ItemStack sent, final ItemStack held, final @Nullable ItemStack carried) {
        if (sent.componentsStrippedDuringDecode().isEmpty()) {
            return Outcome.SENT; // nothing left out (a value changed inside a component does not make the item the one of the server)
        }
        if (sameButForWhatWasLeftOut(sent, held)) {
            return Outcome.KEEP;
        }
        if (carried != null && sameButForWhatWasLeftOut(sent, carried)) {
            return Outcome.CARRIED;
        }
        return held.isEmpty() ? Outcome.SENT : Outcome.KEEP_AND_RESEND;
    }

    /**
     * Whether {@code sent} is {@code held} but for the components left out at the decode: same item, same count, the keys of
     * {@code held} are exactly the keys that came and the keys left out, and each component that came (and each one removed) is
     * as {@code held} has it. What was left out is not compared: it never arrived. Nothing left out: not the same.
     */
    public static boolean sameButForWhatWasLeftOut(final ItemStack sent, final ItemStack held) {
        final Set<DataComponentType<?>> leftOut = sent.componentsStrippedDuringDecode();
        if (leftOut.isEmpty() || sent.isEmpty() || held.isEmpty() || !ItemStack.isSameItem(sent, held) || sent.getCount() != held.getCount()) {
            return false;
        }
        final Reference2ObjectMap<DataComponentType<?>, Object> sentPatch = sent.getComponentsPatch().map;
        final Reference2ObjectMap<DataComponentType<?>, Object> heldPatch = held.getComponentsPatch().map;
        if (heldPatch.size() != sentPatch.size() + leftOut.size()) {
            return false;
        }
        for (final DataComponentType<?> type : leftOut) {
            if (sentPatch.containsKey(type) || !heldPatch.containsKey(type)) {
                return false;
            }
        }
        for (final Map.Entry<DataComponentType<?>, Object> component : Reference2ObjectMaps.fastIterable(sentPatch)) {
            if (!Objects.equals(heldPatch.get(component.getKey()), component.getValue())) {
                return false;
            }
        }
        return true;
    }
}
