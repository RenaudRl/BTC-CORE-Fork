package com.infernalsuite.asp.plugin.config;

import com.infernalsuite.asp.api.world.properties.SlimeProperties;
import com.infernalsuite.asp.api.world.properties.SlimePropertyMap;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.BufferedReader;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Dependency-free checks for the difficulty of the worlds of worlds.yml (task 6.9), in this module's idiom
 * ({@code main} + assertions).
 *
 * <p>At stake: {@code /swm add} wrote the peaceful default into worlds.yml, which overrides the real difficulty of the world file at
 * every start. And a world of worlds.yml without difficulty runs on peaceful, where every hostile mob is removed: that behaviour is NOT
 * changed (building worlds rely on it), but it must no longer be silent.
 */
public final class WorldDifficultyCheck {

    private WorldDifficultyCheck() {
    }

    public static void main(final String[] args) throws Exception {
        final WorldData silent = read("source: file\n");
        check(!silent.hasExplicitDifficulty(), "an entry of worlds.yml without difficulty is recognised as implicit");
        check("peaceful".equals(silent.getDifficulty()), "an entry without difficulty keeps running on peaceful, as before");
        check("peaceful".equals(silent.toPropertyMap().getValue(SlimeProperties.DIFFICULTY)),
                "the world loaded from an entry without difficulty is peaceful, as before");
        check("peaceful".equals(SlimeProperties.DIFFICULTY.getDefaultValue()),
                "the API default of the property stays peaceful: other plugins rely on it");
        check(!write(silent).contains("difficulty"), "saving worlds.yml does not write a difficulty nobody stated");

        final WorldData stated = read("difficulty: normal\n");
        check(stated.hasExplicitDifficulty() && "normal".equals(stated.getDifficulty()), "a difficulty stated in worlds.yml is respected");
        check("normal".equals(stated.toPropertyMap().getValue(SlimeProperties.DIFFICULTY)), "the world is loaded on the stated difficulty");
        check(write(stated).contains("difficulty: normal"), "a stated difficulty is saved");
        check("peaceful".equals(read("difficulty: peaceful\n").getDifficulty())
                && read("difficulty: peaceful\n").hasExplicitDifficulty(), "peaceful stated on purpose is explicit");

        final List<String> warnings = new ArrayList<>();
        WorldDifficultyAdvice.warnOnce("creatif_iles", silent, warnings::add);
        check(warnings.size() == 1, "a world without difficulty is warned about");
        check(warnings.get(0).contains("creatif_iles") && warnings.get(0).contains("difficulty:"),
                "the warning names the world and tells what to add");
        WorldDifficultyAdvice.warnOnce("creatif_iles", silent, warnings::add);
        check(warnings.size() == 1, "the warning of a world comes once");
        WorldDifficultyAdvice.warnOnce("autre_monde", silent, warnings::add);
        check(warnings.size() == 2, "another world is warned about on its own");
        WorldDifficultyAdvice.warnOnce("monde_normal", stated, warnings::add);
        check(warnings.size() == 2, "a world that states its difficulty is never warned about");

        // /swm add: the difficulty of the file must reach worlds.yml, which overrides the file at every start.
        final SlimePropertyMap hard = new SlimePropertyMap();
        hard.setValue(SlimeProperties.DIFFICULTY, "HARD");
        final WorldData added = new WorldData();
        added.adoptDifficultyOf(hard);
        check(added.hasExplicitDifficulty() && "hard".equals(added.getDifficulty()),
                "/swm add keeps the difficulty of the world file in worlds.yml, in lower case");
        check("hard".equals(added.toPropertyMap().getValue(SlimeProperties.DIFFICULTY)),
                "the world added keeps its difficulty at the next start");
        check("HARD".equals(hard.getValue(SlimeProperties.DIFFICULTY)), "the world file itself is not changed");

        final SlimePropertyMap peaceful = new SlimePropertyMap();
        peaceful.setValue(SlimeProperties.DIFFICULTY, "peaceful");
        final WorldData addedPeaceful = new WorldData();
        addedPeaceful.adoptDifficultyOf(peaceful);
        check(addedPeaceful.hasExplicitDifficulty(), "a world file that states peaceful on purpose is copied as stated");

        final SlimePropertyMap none = new SlimePropertyMap();
        final WorldData addedNone = new WorldData();
        addedNone.adoptDifficultyOf(none);
        check(!addedNone.hasExplicitDifficulty() && "peaceful".equals(addedNone.getDifficulty()),
                "/swm add of a file without difficulty changes nothing: it stays implicit, on the API default");
        check(none.getProperties().isEmpty(), "the world file is not given a difficulty nobody stated");

        // /swm import: a new world, the Anvil reader states no difficulty.
        final SlimePropertyMap anvil = new SlimePropertyMap();
        check("normal".equals(WorldData.explicitDifficultyOf(anvil)) && "normal".equals(anvil.getValue(SlimeProperties.DIFFICULTY))
                && anvil.getProperties().containsKey(SlimeProperties.DIFFICULTY.getKey()),
                "an imported world is given normal explicitly before it is saved");
        final SlimePropertyMap upper = new SlimePropertyMap();
        upper.setValue(SlimeProperties.DIFFICULTY, "EASY");
        check("easy".equals(WorldData.explicitDifficultyOf(upper)), "a difficulty an imported world states is kept, in lower case");

        System.out.println("WorldDifficultyCheck: all checks passed");
    }

    private static WorldData read(final String yaml) throws Exception {
        final YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
                .source(() -> new BufferedReader(new StringReader(yaml))).build();
        final WorldData data = loader.load().get(WorldData.class);
        check(data != null, "the entry is read");
        return data;
    }

    private static String write(final WorldData data) throws Exception {
        final StringWriter out = new StringWriter();
        final YamlConfigurationLoader loader = YamlConfigurationLoader.builder().sink(() -> new java.io.BufferedWriter(out)).build();
        final CommentedConfigurationNode node = CommentedConfigurationNode.root();
        node.set(WorldData.class, data);
        loader.save(node);
        return out.toString();
    }

    private static void check(final boolean condition, final String what) {
        if (!condition) {
            throw new AssertionError(what);
        }
    }
}
