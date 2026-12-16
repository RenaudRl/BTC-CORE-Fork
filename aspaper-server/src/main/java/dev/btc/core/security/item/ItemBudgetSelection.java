package dev.btc.core.security.item;

import java.util.ArrayList;
import java.util.List;

/**
 * Which components of an item go when all of them together weigh more than the item may (security.item-components
 * max-nodes-per-item and max-string-chars): the heaviest first, until what is left fits. The order of the map of the
 * item must not decide, because it is not stable (a client that reorders its components would choose what is lost).
 */
public final class ItemBudgetSelection {

    private ItemBudgetSelection() {
    }

    /** A component and what it weighs; {@code id} (the registry key) breaks a tie, so the choice is the same everywhere. */
    public record Weighted<K>(K key, String id, long nodes, long stringChars) {
    }

    /**
     * The parts to remove, in the order they go, empty when the parts fit. While the nodes are over, the part with the most
     * nodes goes; when only the characters are over, the part with the most characters goes.
     */
    public static <K> List<Weighted<K>> overBudget(final List<Weighted<K>> parts, final long maxNodes, final long maxStringChars) {
        long nodes = 0L;
        long stringChars = 0L;
        for (final Weighted<K> part : parts) {
            nodes = saturatingAdd(nodes, part.nodes());
            stringChars = saturatingAdd(stringChars, part.stringChars());
        }
        if (nodes <= maxNodes && stringChars <= maxStringChars) {
            return List.of();
        }

        final List<Weighted<K>> remaining = new ArrayList<>(parts);
        final List<Weighted<K>> removed = new ArrayList<>();
        while (!remaining.isEmpty() && (nodes > maxNodes || stringChars > maxStringChars)) {
            final boolean byNodes = nodes > maxNodes;
            Weighted<K> heaviest = remaining.getFirst();
            for (final Weighted<K> part : remaining) {
                if (heavier(part, heaviest, byNodes)) {
                    heaviest = part;
                }
            }
            remaining.remove(heaviest);
            removed.add(heaviest);
            nodes -= heaviest.nodes();
            stringChars -= heaviest.stringChars();
        }
        return removed;
    }

    private static <K> boolean heavier(final Weighted<K> candidate, final Weighted<K> than, final boolean byNodes) {
        final long first = byNodes ? candidate.nodes() : candidate.stringChars();
        final long second = byNodes ? than.nodes() : than.stringChars();
        if (first != second) {
            return first > second;
        }
        final long otherFirst = byNodes ? candidate.stringChars() : candidate.nodes();
        final long otherSecond = byNodes ? than.stringChars() : than.nodes();
        if (otherFirst != otherSecond) {
            return otherFirst > otherSecond;
        }
        return candidate.id().compareTo(than.id()) < 0;
    }

    private static long saturatingAdd(final long a, final long b) {
        final long sum = a + b;
        return ((a ^ sum) & (b ^ sum)) < 0L ? Long.MAX_VALUE : sum;
    }
}
