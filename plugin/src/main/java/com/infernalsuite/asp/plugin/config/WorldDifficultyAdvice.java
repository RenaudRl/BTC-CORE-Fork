package com.infernalsuite.asp.plugin.config;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Tells the administrator, once per world, that worlds.yml states no difficulty for it. Such a world runs on the API default
 * (peaceful), where every hostile mob is removed at once: it is a fine choice for a building world, but it should be a stated one.
 * Nothing about the behaviour changes; only the silence.
 */
public final class WorldDifficultyAdvice {

    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private WorldDifficultyAdvice() {
    }

    /** Sends the warning to {@code sink} the first time it is asked for this world, and never when the difficulty is stated. */
    public static void warnOnce(final String worldName, final WorldData data, final Consumer<String> sink) {
        if (data.hasExplicitDifficulty() || !WARNED.add(worldName)) {
            return;
        }
        sink.accept(message(worldName));
    }

    static String message(final String worldName) {
        return "World " + worldName + " has no difficulty in worlds.yml: it runs on peaceful, where every hostile mob is removed. "
                + "Add 'difficulty: peaceful' (or easy, normal, hard) under the world to state it.";
    }
}
