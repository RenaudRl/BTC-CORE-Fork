package dev.btc.core.slime;

import com.infernalsuite.asp.api.world.SlimeWorld;
import java.util.Map;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.LongBinaryTag;
import net.minecraft.world.level.storage.PrimaryLevelData;

/**
 * BTC-CORE (6.5): the game time of a Slime world, kept in its extra data.
 *
 * <p>The level data of a Slime world is made anew at each load, so its game time used to start at 0 again. Things inside the world
 * keep absolute game times: a villager's {@code LastRestock}, a brain's memories, a cooldown. Those were then in the future of
 * the world, and nothing happened until the clock caught up. The scheduled ticks of the chunks are saved as delays, relative to the
 * time they are saved at, and registered from the time the level has when the chunk loads: they follow without any change.
 *
 * <p>A world saved before this had no such value: it wakes up at 0 as it always did.
 */
public final class WorldGameTime {

    /** Key of the world's extra data. */
    public static final String EXTRA_KEY = "BtcGameTime";

    private WorldGameTime() {
    }

    /** Writes {@code gameTime} into {@code extra}, the extra data of a copy of a world about to be saved. */
    public static void store(Map<String, BinaryTag> extra, long gameTime) {
        extra.put(EXTRA_KEY, LongBinaryTag.longBinaryTag(gameTime));
    }

    /** Gives the level data of the world about to be loaded the game time it was saved at; unchanged when the world holds none. */
    public static void restore(SlimeWorld world, PrimaryLevelData data) {
        if (world.getExtraData().get(EXTRA_KEY) instanceof LongBinaryTag saved && saved.value() > 0L) {
            data.setGameTime(saved.value());
        }
    }
}
