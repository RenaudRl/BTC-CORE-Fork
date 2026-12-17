# BTC Core Public API

## Overview

BTC Core provides a public API for external plugins to access its features. The API is split into three parts:

- **`dev.btc.core.api.BTCCoreAPI`** — General features (Zero Features, combat, vanish, performance, etc.)
  - Interface in the `api` module, implementation resolved at runtime via `Services.service()`
- **`com.infernalsuite.asp.api.BTCCoreVisualAPI`** — Packet-based display entities and virtual inventories
- **`com.infernalsuite.asp.api.BTCCoreAPI`** (interface) — SlimeWorld management (load, clone, migrate)

## Maven Dependency

```xml
<repository>
    <id>btcstudio</id>
    <url>https://borntocraftstudio.net/repo/</url>
</repository>

<dependency>
    <groupId>dev.btc.core</groupId>
    <artifactId>api</artifactId>
    <version>26.3.build.7-alpha</version>
    <scope>provided</scope>
</dependency>
```

## BTCCoreAPI (dev.btc.core.api)

### Getting the API instance

```java
BTCCoreAPI api = BTCCoreAPI.instance();
```

### Zero Features

```java
// Server-wide: no vanilla recipe / advancement is loaded, but both systems stay usable
// for custom content. The worldName argument is ignored for these two keys.
// true when the WHOLE subsystem is off (no recipe / no advancement at all, custom included).
// Removing only the vanilla content is a separate switch: btccore.yml -> vanilla-content.
boolean noRecipesAtAll = api.isZeroFeatureEnabledFor("recipes", worldName);
boolean noAdvancementsAtAll = api.isZeroFeatureEnabledFor("advancements", worldName);

// Per-world keys: "stats", "light_engine", "collisions", "cramming",
// "block_updates", "sleep_tick", "void_generator"
boolean noCollisions = api.isZeroFeatureEnabledFor("collisions", worldName);
```

### Block Value Cache (Island Level)

```java
// Get cached chunk value (uses world name, not NMS level)
double value = api.getChunkValue(worldName, chunkX, chunkZ);

// Update cache
api.setChunkValue(worldName, chunkX, chunkZ, newValue);
api.addToChunkValue(worldName, chunkX, chunkZ, delta);
api.invalidateChunk(worldName, chunkX, chunkZ);
```

### Combat System

```java
boolean inCombat = api.isInCombat(player);
int remaining = api.getRemainingCombatTime(player);
api.tagCombat(player);
api.untagCombat(player);
```

### Vanish

```java
int level = api.getVanishLevel(player);
boolean vanished = api.isVanished(player);
```

### Performance

```java
boolean shouldCollide = api.shouldCalculateCollision(entity, nearbyCount);
boolean shouldSend = api.shouldSendParticle(player, location);
boolean shouldSound = api.shouldSendSound(player, location);
```

### Cross-World Entity Transfer

```java
List<Entity> transferred = api.transferOwnedEntities(player, destination);
List<Entity> owned = api.findOwnedEntities(player, 16.0);
boolean owned = api.isOwnedBy(entity, playerUUID);
```

### CPS

```java
int cps = api.getPlayerCPS(player);
```

### DAB Exemption

Force an entity to always tick its AI, bypassing DAB (Dynamic Activation of Brain).
Useful for boss mobs that must remain active regardless of player proximity.

```java
api.setEntityAlwaysTick(bossEntity);
boolean alwaysTicks = api.isEntityAlwaysTick(entity);
```

### Per-entity tracking range

Track one entity at its own range — a boss seen from far away — without raising the range of
every entity of its type. Needs `performance.per-entity-tracking-range.enabled: true` in
`btccore.yml`; with the option off nothing is stored and `TRACKING_RANGE_DEFAULT` is returned.

```java
// Blocks, brought into [TRACKING_RANGE_MIN, TRACKING_RANGE_MAX] = [1, 512]. Returns what the entity now holds.
int held = api.setEntityTrackingRange(bossEntity, 160);
if (held == BTCCoreAPI.TRACKING_RANGE_DEFAULT) { /* option off: the range was not taken */ }

int current = api.getEntityTrackingRange(bossEntity);              // TRACKING_RANGE_DEFAULT when none
api.setEntityTrackingRange(bossEntity, BTCCoreAPI.TRACKING_RANGE_DEFAULT); // back to the type's range
```

The value replaces the range of the entity's type and is treated like it afterwards: scaled by
`entity-broadcast-range-percentage`, widened by passengers, never beyond the viewer's view distance.
It applies at the next tracker tick without the entity being sent again, and is not saved with the
entity. Call it from the thread that owns the entity.

### Zones (enter / leave, no PlayerMoveEvent)

Since `26.3.build.3-alpha`. A box of blocks per world, looked up in a grid of 16 x 16 columns only
when a player changes block, teleports, changes world, joins, respawns or quits. No option; nothing
is done while no zone is registered.

```java
Zone zone = api.registerZone(plugin, world, BoundingBox.of(corner1, corner2), new ZoneListener() {
    @Override public void onEnter(Player player, Zone zone) { /* on the player's own thread */ }
    @Override public void onLeave(Player player, Zone zone) { /* also when the player quits */ }
});
Set<Zone> inside = api.getZones(player);   // what the player stands in
zone.unregister();                          // or api.unregisterZones(plugin); both silent (no onLeave)
```

A block is in the zone when its centre lies in the box; the player stands in the block of its feet.
Zones go with their plugin (disable) and their world (unload). Registering from any thread is safe;
a plugin not enabled or a world not loaded is refused (`IllegalStateException`). For a move or a
teleport within a world the listener runs just before the move is applied, so
`player.getLocation()` still reads the block the player comes from.
A player already inside when the zone is registered enters it at its next change of block. Like
`PlayerMoveEvent`, a player carried by a vehicle it does not drive is not followed.

### MSPT Monitoring

Get the current server MSPT (milliseconds per tick). Plugins can throttle
async tasks when the server is under load.

`getMsptThreshold()` returns the value of `performance.mspt-threshold` from
`btccore.yml`, so plugins honour the operator's tuning instead of hardcoding
their own limit.

```java
if (api.getCurrentMspt() > api.getMsptThreshold()) {
    // Server is lagging — back off async work
}
```

### Maintenance Mode

```java
boolean maintenance = api.isMaintenanceMode();
```

### Resend chunk biomes

Since `26.3.build.6-alpha`. After changing biomes in loaded chunks, resend them to the players
tracking those chunks (the vanilla path used by `/fillbiome`). Chunks that are not loaded are
skipped and never loaded; no game rule is involved. `world` and `chunkKeys` must not be `null`
(a `NullPointerException` is thrown). Call it on the thread owning every chunk of the call
(Folia: the region thread), otherwise an `IllegalStateException` is thrown. It returns how many
chunks were resent, or `-1` when the server cannot do it (the default of the interface).

```java
int resent = api.resendChunkBiomes(world, List.of(Chunk.getChunkKey(0, 0), Chunk.getChunkKey(-1, 2)));
if (resent == -1) { /* not BTC-CORE 26.3.build.6+ */ }
```

### Join Queue

```java
int position = api.getQueuePosition(uuid);
int size = api.getQueueSize();
```

### Player texts (translation)

Since `26.3.build.4-alpha`. A plugin can serve the texts BTC-CORE shows to players (sanctions,
maintenance, queue, ...) in each player's own language. One provider, one owner: another
plugin is refused while the holder is enabled. Without a provider, with a key it does not know, or
when it throws, BTC-CORE shows its own configured text; that default is English for most texts, but
not for all (the lost-lease kick message is French by default). `owner` and `provider` must not be
`null` (a `NullPointerException` is thrown). The console and the logs never go through the provider.
`playerTextKeys()` lists every key BTC-CORE may ask for. Since `26.3.build.5-alpha`,
`holdsPlayerTextProvider(plugin)` confirms that the provider in force is yours: a refused
registration still returns a handle, so check it after registering (`false` once the plugin is
disabled or the handle closed; the default of the interface is `false`).

```java
AutoCloseable handle = api.registerPlayerTextProvider(plugin, (viewer, key, arguments) ->
    Optional.empty()); // empty = "not mine": BTC-CORE shows its own text
```

The provider is called from any thread (async pre-login included): it reads its own in-memory state
only, never blocks, never touches a world. Closing the returned handle is idempotent. Arguments are inserted as given; a sanction reason arrives
as a plain-text component and must stay one.

## BTCCoreVisualAPI (com.infernalsuite.asp.api)

Thread-safe packet dispatch via Folia's region scheduler. All methods can be called from any thread.

### Virtual Inventory

```java
BTCCoreVisualAPI api = BTCCoreVisualAPI.getInstance();
api.sendAsyncVirtualInventory(player, containerId, stateId, contents);
```

### Display Entities

```java
VirtualDisplaySpec spec = VirtualDisplaySpec
    .builder(VirtualDisplayType.TEXT, location)
    .text(Component.text("42"))
    .billboard(Display.Billboard.CENTER)
    .interpolationDuration(10)
    .lifetimeTicks(20)
    .build();

VirtualDisplayHandle handle = api.spawnDisplay(player, spec);
api.updateDisplay(
    handle,
    VirtualDisplayUpdate.transform(newLocation, newTransformation, 10)
);
api.destroyDisplay(handle);
```

The handle is bound to its viewer. Updates are sparse, display interpolation
runs client-side, and a positive `lifetimeTicks` automatically removes the
display through the viewer's Folia entity scheduler.

The legacy `spawnAsyncDisplayEntity`, `updateAsyncDisplayEntity`, and
`destroyAsyncDisplayEntity` methods remain temporarily available for existing
consumers.

## BlockOverlayAPI (dev.btc.core.api.overlay)

Blocks shown to one player only, served by the server itself (AD-083): they survive chunk resends,
vanilla updates on a covered cell are rewritten for that player, interactions with a covered cell
fire `PlayerOverlayBlockInteractEvent` (sequence acknowledged, world untouched), and cells marked
solid count as ground for the flight checks.

```java
BlockOverlayAPI.find().ifPresent(api -> {
    PlayerBlockOverlay overlay = api.overlay(player);       // on the player's owning thread
    overlay.setBlocks(player.getWorld(), Map.of(new BlockVector(0, 64, 0),
        Material.OAK_PLANKS.createBlockData()), true);       // one packet per touched section
    overlay.removeBlocks(player.getWorld(), List.of(new BlockVector(0, 64, 0)));
});
```

The overlay is emptied on world change, respawn in another world and disconnect. Threading, limits
and life cycle: see the `dev.btc.core.api.overlay` package Javadoc.

## SlimeWorld API (com.infernalsuite.asp.api.BTCCoreAPI)

```java
BTCCoreAPI slimeAPI = BTCCoreAPI.instance();

// Read a world from a loader
SlimeWorld world = slimeAPI.readWorld(loader, "worldName", false, propertyMap);

// Load it into the server
SlimeWorldInstance instance = slimeAPI.loadWorld(world, true);

// Clone an unloaded world (for island templates)
SlimeWorld clone = slimeAPI.cloneUnloadedWorld("template", "player_island", loader, null);

// Save and migrate
slimeAPI.saveWorld(world);
slimeAPI.migrateWorld("worldName", oldLoader, newLoader);

// Delete a world from its loader (since 26.3.build.7-alpha). Waits for the last save of the world
// still being written, so the world cannot come back when that save lands. Blocking I/O: call it
// off the main thread and off region threads, after the world is unloaded.
slimeAPI.deleteWorld(loader, "player_island");
```

## Custom Events

### EntityTargetPlayerEvent

Fired when an entity targets a player. Can be cancelled.

```java
@EventHandler
public void onTarget(EntityTargetPlayerEvent event) {
    Player target = event.getTarget();
    EntityTargetPlayerEvent.TargetReason reason = event.getReason();
    event.setCancelled(true); // Cancel targeting
}
```

### PreDamageCalculationEvent

Fired BEFORE vanilla damage calculation (armor, enchant, resistance).
Plugins can read, modify, or cancel the base damage before any reduction is applied.
NMS hook #32 in `LivingEntity.hurt()` — fires before `actuallyHurt()` is called.

```java
@EventHandler(priority = EventPriority.LOW)
public void onPreDamage(PreDamageCalculationEvent event) {
    Entity damagee = event.getDamagee();
    Entity damager = event.getDamager();
    double baseDamage = event.getBaseDamage();

    // Modify damage before armor calculation
    event.setBaseDamage(baseDamage * 1.5); // 50% more damage

    // Or cancel entirely
    event.setCancelled(true);
}
```
