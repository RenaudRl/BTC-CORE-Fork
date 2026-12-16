package dev.btc.core.slime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.level.SlimeBootstrap;
import dev.btc.core.config.BTCCoreConfig;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code world.stable-uuid} (ASP #164, Szybks/AdvancedSlimePaper-Fixes 3c8f29c0, GPL-3.0): a Slime world keeps the same
 * {@code World#getUID()} across unloads and restarts when the option is on, and gets a fresh random one as before when it is off.
 * The level takes the id from {@link SlimeBootstrap#generateId()}; a live {@code SlimeLevelInstance} is out of reach of a unit test.
 */
class StableWorldUuidTest {

    private static final String ISLAND = "btcsky_isle_12ab_overworld_9f3c01de";

    @AfterEach
    void restoreDefault() {
        BTCCoreConfig.worldStableUuid = false;
    }

    private static SlimeBootstrap bootstrapOf(String name) {
        SlimeWorld world = mock(SlimeWorld.class);
        when(world.getName()).thenReturn(name);
        return new SlimeBootstrap(world);
    }

    @Test
    @DisplayName("the option is off unless the operator turns it on")
    void offByDefault() {
        assertFalse(BTCCoreConfig.worldStableUuid);
    }

    @Test
    @DisplayName("on: the same world name gives the same UUID at every load, and it is the one Szybks derives from the name")
    void sameNameSameUuid() {
        BTCCoreConfig.worldStableUuid = true;

        UUID first = bootstrapOf(ISLAND).generateId();
        UUID reloaded = bootstrapOf(ISLAND).generateId();

        assertEquals(first, reloaded, "the world comes back under the UUID it had");
        assertEquals(UUID.nameUUIDFromBytes(("SlimeWorld" + ISLAND).getBytes(StandardCharsets.UTF_8)), first);
    }

    @Test
    @DisplayName("on: two worlds with different names never share a UUID (island clones are told apart by their name)")
    void differentNamesDifferentUuids() {
        BTCCoreConfig.worldStableUuid = true;

        assertNotEquals(bootstrapOf("btcsky_isle_12ab_overworld_9f3c01de").generateId(),
            bootstrapOf("btcsky_isle_12ab_overworld_9f3c01df").generateId());
        assertNotEquals(bootstrapOf("isle").generateId(), bootstrapOf("Isle").generateId());
    }

    @Test
    @DisplayName("on: a Slime world and a world of another kind that bears the same name are not mistaken (the SlimeWorld prefix is part of the hash)")
    void prefixIsPartOfTheHash() {
        BTCCoreConfig.worldStableUuid = true;

        assertNotEquals(UUID.nameUUIDFromBytes(ISLAND.getBytes(StandardCharsets.UTF_8)), bootstrapOf(ISLAND).generateId());
    }

    @Test
    @DisplayName("off: every load draws a new random UUID, as before")
    void randomWhenOff() {
        BTCCoreConfig.worldStableUuid = false;

        UUID first = bootstrapOf(ISLAND).generateId();
        UUID reloaded = bootstrapOf(ISLAND).generateId();

        assertNotEquals(first, reloaded, "a reload gets another UUID");
        assertNotEquals(UUID.nameUUIDFromBytes(("SlimeWorld" + ISLAND).getBytes(StandardCharsets.UTF_8)), first);
        assertEquals(4, first.version(), "random (version 4), not name based");
    }
}
