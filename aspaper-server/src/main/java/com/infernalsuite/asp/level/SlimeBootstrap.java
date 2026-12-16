package com.infernalsuite.asp.level;

import com.infernalsuite.asp.api.world.SlimeWorld;
import dev.btc.core.config.BTCCoreConfig;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

public record SlimeBootstrap(
        SlimeWorld initial
) {

    /**
     * The {@code World#getUID()} this world gets when it is loaded.
     *
     * <p>With {@code world.stable-uuid} on it is derived from the name of the world, so the same Slime world keeps
     * its UUID across unloads and restarts; off, a new random one at each load, as before.
     *
     * <p>BTC-CORE (ASP #164): the derivation is Szybks/AdvancedSlimePaper-Fixes 3c8f29c0 (GPL-3.0), taken
     * behind an option because it changes what {@code World#getUID()} returns.
     */
    public UUID generateId() {
        if (!BTCCoreConfig.worldStableUuid) return UUID.randomUUID();
        return UUID.nameUUIDFromBytes(("SlimeWorld" + this.initial.getName()).getBytes(StandardCharsets.UTF_8));
    }
}
