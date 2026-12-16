package dev.btc.core.security.item;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import io.netty.channel.Channel;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/**
 * What the thread is reading or writing, so the line the console shows when a component of an item is removed can say
 * whose item it was (a player, a block entity, a mob) and which item. The codecs of the components know neither.
 * Nothing is looked up until a line is written: the entry points only keep a reference, and give the previous one back
 * so a nested call (an item inside a box, a block entity read inside a chunk) restores it. Per thread, nothing shared.
 */
public final class ItemSanitationContext {

    private static final String INVALID_ITEM = "<invalid>";
    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);

    private ItemSanitationContext() {
    }

    /** Sets the item being read or written, returns what was set before: give it to {@link #exitItem}. */
    public static @Nullable Object enterItem(final @Nullable Object item) {
        final State state = STATE.get();
        final Object previous = state.item;
        state.item = item;
        return previous;
    }

    public static void exitItem(final @Nullable Object previous) {
        STATE.get().item = previous;
    }

    /**
     * Sets the owner of what is being read or written: an {@link Entity}, a {@link BlockEntity} or the netty
     * {@link Channel} of a player connection. Returns what was set before: give it to {@link #exitHolder}.
     */
    public static @Nullable Object enterHolder(final @Nullable Object holder) {
        final State state = STATE.get();
        final Object previous = state.holder;
        state.holder = holder;
        return previous;
    }

    public static void exitHolder(final @Nullable Object previous) {
        STATE.get().holder = previous;
    }

    /**
     * The codec of an item (a record with an {@code id} field and a {@code components} field) that says which item it is
     * reading or writing while it does. Reading, the item is the {@code id} of the input; writing, {@code itemOf} gives it.
     */
    public static <A> MapCodec<A> contextual(final MapCodec<A> delegate, final Function<A, @Nullable Object> itemOf) {
        return new MapCodec<>() {
            @Override
            public <T> Stream<T> keys(final DynamicOps<T> ops) {
                return delegate.keys(ops);
            }

            @Override
            public <T> DataResult<A> decode(final DynamicOps<T> ops, final MapLike<T> input) {
                final T id = input.get("id");
                final Object previous = enterItem(id == null ? null : ops.getStringValue(id).result().map(ItemSanitationContext::validatedItemId).orElse(INVALID_ITEM));
                try {
                    return delegate.decode(ops, input);
                } finally {
                    exitItem(previous);
                }
            }

            @Override
            public <T> RecordBuilder<T> encode(final A input, final DynamicOps<T> ops, final RecordBuilder<T> prefix) {
                final Object previous = enterItem(itemOf.apply(input));
                try {
                    return delegate.encode(input, ops, prefix);
                } finally {
                    exitItem(previous);
                }
            }

            @Override
            public String toString() {
                return delegate.toString();
            }
        };
    }

    /** The registered name of the item, {@code "<unknown>"} when no codec of an item is running on this thread. */
    public static String describeItem() {
        final Object item = STATE.get().item;
        if (item instanceof Holder<?> holder && holder.value() instanceof Item) {
            return holder.getRegisteredName();
        }
        return item == null ? "<unknown>" : sanitize(item.toString());
    }

    /** The owner, {@code null} when it is unknown (an item built by a plugin and sent from a plugin thread, for instance). */
    public static @Nullable String describeHolder() {
        return describe(STATE.get().holder);
    }

    static @Nullable String describe(final @Nullable Object holder) {
        if (holder == null) {
            return null;
        }
        if (holder instanceof Channel channel) {
            final Connection connection = channel.pipeline().get(Connection.class);
            final ServerPlayer player = connection == null ? null : connection.getPlayer();
            return player != null ? describe(player) : "connection " + sanitize(String.valueOf(channel.remoteAddress()));
        }
        if (holder instanceof Entity entity) {
            final String where = " at " + entity.getBlockX() + " " + entity.getBlockY() + " " + entity.getBlockZ();
            if (entity instanceof Player player) {
                return "player " + sanitize(player.getPlainTextName()) + " (" + player.getStringUUID() + ")" + where;
            }
            return "entity " + EntityType.getKey(entity.getType()) + " " + entity.getStringUUID() + where;
        }
        if (holder instanceof BlockEntity blockEntity) {
            final BlockPos pos = blockEntity.getBlockPos();
            return "block entity " + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()) + " at " + pos.getX() + " " + pos.getY() + " " + pos.getZ();
        }
        return sanitize(holder.toString());
    }

    /** The longest piece of text a client chose that a line of the console carries. */
    private static final int MAX_TEXT = 64;

    /**
     * The one function every text a client chose goes through before the console shows it (the name of a player, an
     * address, anything that is not built by the server): a control character (line breaks, ESC of an ANSI sequence, NUL)
     * and the separators of lines and paragraphs of Unicode become {@code ?}, and the text is cut at 64 characters.
     */
    public static String sanitize(final String text) {
        final int length = Math.min(text.length(), MAX_TEXT);
        final StringBuilder clean = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            final char c = text.charAt(i);
            final int type = Character.getType(c);
            clean.append(type == Character.CONTROL || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR ? '?' : c);
        }
        return clean.toString();
    }

    /** An item id from a client: only the id of an item of the registry goes into the context, anything else reads {@code <invalid>}. */
    private static String validatedItemId(final String id) {
        final Identifier parsed = Identifier.tryParse(id);
        return parsed != null && BuiltInRegistries.ITEM.containsKey(parsed) ? parsed.toString() : INVALID_ITEM;
    }

    private static final class State {
        @Nullable Object item;
        @Nullable Object holder;
    }
}
