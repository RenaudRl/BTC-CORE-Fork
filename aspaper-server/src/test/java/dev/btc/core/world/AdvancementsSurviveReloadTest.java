package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementTree;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.advancements.triggers.ImpossibleTrigger;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.ServerAdvancementManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.util.datafix.DataFixers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * PlayerList#reloadResources re-reads every online player's advancements from disk. It is reached without
 * the /reload command's save too (RecipeManager calls it when a recipe is added or removed through the API),
 * so progress earned since the last save was thrown away (PaperMC/Paper#14546, merge 7996df60). The reload
 * now saves the progress first.
 */
class AdvancementsSurviveReloadTest {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void an_advancement_earned_since_the_last_save_is_still_there_after_the_resources_reload(@TempDir Path directory) throws Exception {
        Identifier id = Identifier.fromNamespaceAndPath("btc", "reload_probe");
        AdvancementHolder holder = Advancement.Builder.advancement()
            .addCriterion("probe", CriteriaTriggers.IMPOSSIBLE.createCriterion(new ImpossibleTrigger.TriggerInstance()))
            .build(id);
        ServerAdvancementManager manager = mock(ServerAdvancementManager.class);
        when(manager.tree()).thenReturn(new AdvancementTree());
        when(manager.get(id)).thenReturn(holder);
        when(manager.getAllAdvancements()).thenReturn(List.of(holder));
        MinecraftServer server = mock(MinecraftServer.class);
        when(server.getAdvancements()).thenReturn(manager);

        PlayerList playerList = mock(PlayerList.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        doNothing().when(playerList).reloadTagData(); // packets and recipes are not what is under test
        doNothing().when(playerList).reloadRecipes();
        ServerPlayer player = mock(ServerPlayer.class);
        PlayerAdvancements advancements = new PlayerAdvancements(DataFixers.getDataFixer(), playerList, manager, directory.resolve("player.json"), player);
        when(player.getAdvancements()).thenReturn(advancements);
        set(playerList, "players", new java.util.concurrent.CopyOnWriteArrayList<>(List.of(player)));
        set(playerList, "server", server);

        advancements.getOrStartProgress(holder).grantProgress("probe"); // earned, never saved

        playerList.reloadResources();

        assertTrue(advancements.getOrStartProgress(holder).isDone(), "the advancement earned before the reload must survive it");
    }

    private static void set(Object target, String field, Object value) throws ReflectiveOperationException {
        Field f = PlayerList.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }
}
