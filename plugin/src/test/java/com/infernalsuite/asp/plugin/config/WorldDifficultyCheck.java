package com.infernalsuite.asp.plugin.config;

import com.infernalsuite.asp.api.world.properties.SlimeProperties;
import com.infernalsuite.asp.api.world.properties.SlimePropertyMap;

/**
 * Dependency-free checks for the difficulty a game world gets in {@link WorldData} (task 6.9), in this module's idiom
 * ({@code main} + assertions).
 *
 * <p>At stake: a world of Advanced Slime Paper that holds no difficulty is on peaceful, where the game removes every hostile mob at
 * once. {@code /swm add} wrote that peaceful into worlds.yml, which then overrode the real difficulty of the world file at the next
 * start. The API default of the property stays peaceful; the game worlds do not.
 */
public final class WorldDifficultyCheck {

    private WorldDifficultyCheck() {
    }

    public static void main(final String[] args) {
        check("normal".equals(new WorldData().getDifficulty()),
                "a world entry that states no difficulty is on normal, not on the peaceful API default");
        check("peaceful".equals(SlimeProperties.DIFFICULTY.getDefaultValue()),
                "the API default of the property stays peaceful: other plugins rely on it");

        final SlimePropertyMap none = new SlimePropertyMap();
        final WorldData added = new WorldData();
        added.adoptDifficultyOf(none);
        check("normal".equals(added.getDifficulty()),
                "a world file without difficulty is given normal in worlds.yml, not peaceful");
        check(none.getProperties().containsKey(SlimeProperties.DIFFICULTY.getKey()),
                "the world about to be loaded is given the difficulty explicitly, so it matches worlds.yml");
        check("normal".equals(none.getValue(SlimeProperties.DIFFICULTY)),
                "the difficulty given to the world is normal");

        final SlimePropertyMap hard = new SlimePropertyMap();
        hard.setValue(SlimeProperties.DIFFICULTY, "hard");
        final WorldData hardEntry = new WorldData();
        hardEntry.adoptDifficultyOf(hard);
        check("hard".equals(hardEntry.getDifficulty()), "a difficulty stated by the world file is kept in worlds.yml");
        check("hard".equals(hard.getValue(SlimeProperties.DIFFICULTY)), "a difficulty stated by the world file is not changed");

        final SlimePropertyMap peaceful = new SlimePropertyMap();
        peaceful.setValue(SlimeProperties.DIFFICULTY, "peaceful");
        final WorldData peacefulEntry = new WorldData();
        peacefulEntry.adoptDifficultyOf(peaceful);
        check("peaceful".equals(peacefulEntry.getDifficulty()), "a world file that states peaceful on purpose stays peaceful");

        check("normal".equals(WorldData.explicitDifficultyOf(new SlimePropertyMap())),
                "the import of a world without difficulty (Anvil reader) is given normal before it is saved and loaded");
        final SlimePropertyMap upper = new SlimePropertyMap();
        upper.setValue(SlimeProperties.DIFFICULTY, "EASY");
        check("easy".equals(WorldData.explicitDifficultyOf(upper)), "the difficulty written to worlds.yml is in lower case");

        System.out.println("WorldDifficultyCheck: all checks passed");
    }

    private static void check(final boolean condition, final String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }
}
