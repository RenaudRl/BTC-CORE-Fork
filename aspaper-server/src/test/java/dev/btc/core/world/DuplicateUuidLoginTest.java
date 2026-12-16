package dev.btc.core.world;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.EntityLookup;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.Test;

/**
 * Scissors-ASP patch 0002 (7.8): a joining player whose UUID is the UUID of an entity that is not a player. The level
 * cast the entity it found to a player to remove it, so the entity (a corrupted or hand-made save, a plugin that gave
 * its entity the UUID of a player) made the login throw a ClassCastException out of the add of the player.
 */
@AllFeatures
class DuplicateUuidLoginTest {
    private static final UUID SHARED = UUID.fromString("b0b03ff6-3517-4042-8865-88837e21efc1");

    private static ServerLevel levelThatHolds(Entity existing, EntityLookup lookup) {
        ServerLevel level = mock(ServerLevel.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
        doReturn(existing).when(level).getEntity(SHARED);
        doReturn(lookup).when(level).moonrise$getEntityLookup();
        return level;
    }

    private static ServerPlayer joining() {
        ServerPlayer player = mock(ServerPlayer.class);
        when(player.getUUID()).thenReturn(SHARED);
        return player;
    }

    @Test
    void an_entity_that_is_not_a_player_with_the_uuid_of_a_joining_player_is_discarded_and_the_player_is_added() {
        Entity existing = mock(Entity.class);
        EntityLookup lookup = mock(EntityLookup.class);
        ServerLevel level = levelThatHolds(existing, lookup);
        ServerPlayer player = joining();

        assertDoesNotThrow(() -> level.addNewPlayer(player));

        verify(existing).unRide();
        verify(existing).discard();
        verify(lookup).addNewEntity(player);
    }

    @Test
    void a_player_with_the_uuid_of_a_joining_player_is_still_removed_as_a_player() {
        ServerPlayer existing = mock(ServerPlayer.class);
        EntityLookup lookup = mock(EntityLookup.class);
        ServerLevel level = levelThatHolds(existing, lookup);
        doNothing().when(level).removePlayerImmediately(any(), any());
        ServerPlayer player = joining();

        assertDoesNotThrow(() -> level.addNewPlayer(player));

        verify(level).removePlayerImmediately(existing, Entity.RemovalReason.DISCARDED);
        verify(existing, never()).discard();
        verify(lookup).addNewEntity(player);
    }
}
