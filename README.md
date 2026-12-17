# BTC-CORE

![Java Version](https://img.shields.io/badge/Java-25-orange)
![Build Status](https://img.shields.io/badge/build-passing-brightgreen)
![Target](https://img.shields.io/badge/Target-BTCCORE%2026.3-blue)
![Base](https://img.shields.io/badge/Base-AdvancedSlimePaper%2026.3-purple)
[![Wiki](https://img.shields.io/badge/Wiki-DeepWiki-blue)](https://deepwiki.com/RenaudRl/BTC-CORE-Fork)

**BTC-CORE is a high-performance Paper fork for Minecraft 26.3, built on AdvancedSlimePaper (Slime
worlds / SWM).** It cherry-picks measured optimisations from Purpur, Leaf, Pufferfish, DivineMC,
SparklyPaper and Lithium, adds its own (redstone compiler, world freeze at rest, shared chunk packets,
raytrace culling, parallel world ticking), and ships an integrated anti-cheat (Sentinel), chat guard,
bounds on what a client or a plugin can make an item weigh (anti-exploit fixes taken from Scissors-ASP),
protection of the entities of Slime islands, PostgreSQL statistics and a CloudNet-ready proxy bridge for
[BTC Velocity](https://github.com/RenaudRl/BTCVelocity).
Measured: **220 → 33.8 ms MSPT with 50 players on 50 Slime islands** — see [Performance](#performance--measured).

## Documentation
 [API.md](API.md) for the public plugin API documentation.

## Building from Source

BTC-CORE is a **Paperweight v2 (Moonrise)** server fork. Building it decompiles Paper (via Mache), applies the BTC patches, and produces a runnable Paperclip server jar.

### Prerequisites
- **JDK 25** — `java -version` must report **25** ([Temurin 25](https://adoptium.net/) recommended). Everything targets Java 25; older JDKs fail at configuration.
- **Git** and **Python 3** (Python is only needed for the NMS hook script in step 2).
- **~10 GB free RAM** — the Gradle build runs with `-Xmx10g` (see `gradle.properties`).
- **Internet on the first build** — it downloads Paper, the Mache decompiler and dependencies. `--offline` only works *after* one successful online build.

### Build steps

> On Windows, use `gradlew.bat` instead of `./gradlew`.

```bash
git clone https://github.com/RenaudRl/BTC-CORE-Fork.git
cd BTC-CORE-Fork
git checkout main

# 1. Register the aspaper fork in the generated build files (idempotent, must run first)
python scripts/register-aspaper-fork.py

# 2. Decompile Paper (Mache) + apply every patch, BTC hooks included   (first run: ~10-15 min)
./gradlew applyAllPatches

# 3. Build the runnable server jar (compile + Mojmap reobf + Paperclip assembly)
./gradlew :aspaper-server:createPaperclipJar

# 4. (optional) Build every module — plugin, loaders, importer, bridge
./gradlew assemble
```

Every [release](https://github.com/RenaudRl/BTC-CORE-Fork/releases) ships the three jars of one
build: `aspaper-paperclip-<version>.jar`, `btccore-plugin-<version>.jar` and `btccore-api-<api version>.jar`.

### Output artifacts
| Path | Description |
|------|-------------|
| `aspaper-server/build/libs/aspaper-paperclip-<version>.jar` | **Runnable server** (Paperclip) — deploy this |
| `plugin/build/libs/btccore-plugin-<version>.jar` | **BTCCore plugin** — SlimeWorld runtime, BTC Core modules and the BTCVelocity bridge. Deploy this alongside the paperclip |
| `importer/build/libs/importer-<version>.jar` | World importer |

### Run
```bash
java -Xms4G -Xmx6G -XX:+UseZGC -jar aspaper-paperclip-26.3.build.3.jar nogui
```

### Troubleshooting
- **`paperApiVersion` (`gradle.properties`)** must be a *real, published* paper-api build (e.g. `26.3.build.191-stable`). It is intentionally **decoupled** from the fork's own `version`, which is a fork identity string, **not** a paper-api coordinate.
- **After editing Access Transformers (`build-data/aspaper.at`)**, the paperweight task cache does not detect the change. Delete `aspaper-server/.gradle/caches/paperweight/taskCache/mergeAspaperATs.at`, then re-run `./gradlew applyAllPatches` to re-apply the ATs to the decompiled source.
- **`--offline`** fails on a fresh clone — run one full online build first; subsequent builds can use it.
- **Editing generated `.patch` files by hand** (`aspaper-server/minecraft-patches/`) requires **CRLF** line endings and a single space `" "` for blank context lines; prefer fixing the source and running `./gradlew rebuildMinecraftSourcePatches` / `rebuildMinecraftFeaturePatches`.

## Developer API

### Gradle (Kotlin DSL)
```kotlin
repositories { maven("https://borntocraftstudio.net/repo/") }
dependencies { compileOnly("dev.btc.core:api:26.3.build.7-alpha") }
java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
```

### Maven
```xml
<repository><id>btcstudio</id><url>https://borntocraftstudio.net/repo/</url></repository>
<dependency>
    <groupId>dev.btc.core</groupId>
    <artifactId>api</artifactId>
    <version>26.3.build.7-alpha</version>
    <scope>provided</scope>
</dependency>
```

## Fork Heritage

Only **one** of these is a base — the rest are patch sources. Confusing the two is what turns a
version bump into a hunt across several repositories.

| Fork | Integration | Key Features |
|------|-------------|--------------|
| **AdvancedSlimePaper** | **Base** — this fork is a copy of it | Native SRF, database backends (MySQL/Redis/Mongo), instant instancing |
| **Paper** | Upstream of the base | Async chunk loading, modern API, performance patches. This fork follows `ver/26.3` (base: build 277) and carries the fixes Paper has not merged yet (advancements saved before a reload, a denied block that no longer swallows an allowed item use, the command-tree races, the leaks of the Bukkit and entity schedulers, the join teleport anchor) |
| **AdvancedSlimePaper forks (Szybks)** | Patch source | ASP fixes not yet merged upstream: the world's persistent data container read back from a Slime world (ASP #177), the optional stable world UUID (ASP #164), a chunk-load task that completes when cancelled (ASP #211), the reuse of `getSections()` at save (ASP #208) |
| **Scissors-ASP** | Patch source (GPL-3.0, base Paper 26.3 build 273) | Anti-exploit fixes: oversized stacks brought back to their limit, unsafe equipment, bounds on the work the codecs of item components may do, instant-effect overflow, nested commands, a crowd of minecarts, a duplicate entity UUID. Limits that could touch content are behind a key (`security.*`, `performance.minecarts`) |
| **Canvas** | Patch source | Each world's full autosave at its own phase (`world.autosave-spread`); a container tied to a place closed when its player is teleported |
| **Purpur** | Patch source (~17 injections) | WASD minecarts, configurable minecart speed, elytra kinetic damage toggle, no item cooldown in creative |
| **Leaf** | Patch source | Async mob spawning toggle; async pathfinding (opt-in, from Petal and Kaiiju as Leaf carries it). The first async entity tracker and pathfinding hooks were removed as unsafe |
| **DivineMC** | Patch source | Parallel entity tracker (opt-in, narrowed to a read-only scan); parallel world ticking (opt-in, experimental, being ported in steps) |
| **Pufferfish** | Patch source | DEAR/DAB, suffocation optimization, inactive goal throttle |

> **Not Folia.** The base is single-region: there is not one Folia or regionised patch in this fork.
> The `dev.btc.core` code is *written* against the region scheduler API (`Bukkit.getRegionScheduler()`),
> so it stays portable, but the server does not run regionised threading today.

Declare every upstream in one command, and see how far behind each one we are:

```bash
python scripts/setup-upstreams.py --status
```

Read **[.docs/upstream-maintenance.md](.docs/upstream-maintenance.md)** before attempting a version
bump: it measures what a merge currently costs, and names the three deleted patches that make that
cost recur at every release.

## Design Philosophy

BTC-CORE follows a **"cherry-picking"** strategy — the best optimizations from each fork, ported one
by one, measured, and kept **behind an option, off by default** whenever they change behaviour.

> [!WARNING]
> BTC-CORE introduces deep changes to the server core. Paper plugins run as on Paper with every
> option off; read [Threading](#threading--read-this-first) before turning on the parallel options.

## Performance — Measured

All figures below come from the same local bench, not from estimates: a Ryzen 5 5600 (6 cores),
50 SoulFire bots on 50 separate SlimeWorld islands, MSPT sampled over RCON. Every number is a
**median over 30+ samples**; the campaign scripts live outside this repo.

### Load: 50 players on 50 islands

| Stage | MSPT (median) | What changed |
|---|---:|---|
| Baseline (2026-08-15) | ~220 | — |
| After redstone write-back fix | 147–182 | see redstone table below |
| **Locator bar disabled** | **~117** | `locator_bar` is O(players²) per world |
| **MiniMessage + world-lookup caches** | **33.8** | see below |

Reference points: 50 ms is the 20 TPS ceiling, 40 ms is this server's `mspt-threshold`.
The bench sits **under both**, with 50 players online.

Two optimisations account for the last step, both in the Typewriter engine rather than in the
server core:

- **MiniPlaceholders resolvers cached per tick.** Every text parse rebuilt the whole `TagResolver`
  by walking all registered expansions — ~14% of the server thread. The cache expires each tick, so
  a reload still takes effect within one tick.
- **World lookup by name.** `Position → Location` called `UUID.fromString` on a world *name*
  (throwing an exception every time) and then scanned the world list with `equalsIgnoreCase`.
  With ~50 loaded worlds this was the hottest leaf of the entire tick (~7%). Name→uid is now
  memoised, while the world itself is still resolved by the server, so an unloaded world still
  resolves to null.

Combined effect, measured back-to-back on identical fresh restarts: **57.0 → 33.8 ms (−41%)**.

### Redstone: BTC-CORE compiler vs Alternate Current

Bench: 167-node circuit, lever driven at 2.5 Hz, 3 × 2000 ticks.

| | Cost per tick | Neighbour updates |
|---|---:|---:|
| BTC-CORE compiler (before fix) | 0.1008 ms | 461 |
| Alternate Current | 0.0480 ms | — |
| **BTC-CORE compiler** | **0.0100 ms** | **0** |

**≈4.8× faster than Alternate Current** (per-pass range 4.3–7.0× — Alternate Current is the noisy
side, so treat the range as the result, not a single figure). The control point did not move
(AC measured 0.0472 before and 0.0480 after), so the reversal is not bench drift.

The original defect was that the compiler's write-back used `Level#setBlock` without
`UPDATE_KNOWN_SHAPE`, paying full neighbour/shape updates on every dust block rewritten — it was
saving 184× the updates while paying for its writes on a far heavier path.

### Per-island cost (no players)

50 deliberately heavy islands (225 chunks each, full wheat cover, 480 hoppers + 480 chests,
60 hopper ping-pong pairs, 225 persistent mobs) tick at **37.9 ms total** — ~0.80 ms per island,
3.3 µs per entity-ticking chunk, scaling linearly. Cost tracks the **number of ticketed chunks**,
not what is inside them.

> [!NOTE]
> No vanilla or stock-Paper baseline was measured for the load scenario: a 50-world skyblock has no
> meaningful vanilla equivalent, and quoting one would be an invention. The Alternate Current
> comparison above *is* a like-for-like measurement on the same bench. Numbers were taken on fresh
> restarts; a long-running server with matured crops and fully activated islands will read higher.

## Project Status

| Area | Status |
|---|---|
| **26.3 migration** | **Done.** The fleet runs on 26.3; batched recipe registration validated on the bench (2,161 recipes in 740 ms); Anti-Xray validated on Slime worlds. |
| **Core optimisation plan** | **Done** (closed 2026-11-13): every option of [What BTC-CORE Adds](#what-btc-core-adds) runs together on the bench, Anti-Xray included. Options that change behaviour stay **off by default**. |
| **Sentinel** (anti-cheat, integrity, sanctions) | **Done** (integrity platform and enforce readiness closed 2026-11-14). Checks re-proven on 26.3 with SoulFire bots; the false positives found there (tick-end flood, wall-hit) are fixed and the recount is zero. Ships in **`observe` mode by default**: arming `enforce` is an operator choice, made one check at a time. Sanctions record the player's name. |
| **CloudNet integration** (service identity, `btc:bridge` v2) | **Done.** Signed bridge v2, clean shutdown and service registry validated end to end on the BTC test network with real Java and Bedrock players. |
| **Upstream check-up** (December 2026) | **Done.** Base moved to Paper 26.3 build 277; the ASP fixes that were missing, the Paper fixes that were not merged upstream and the Scissors-ASP anti-exploit fixes are ported, each with a test that fails without it. Replayed with SoulFire bots on a local bench (islands, creative, lobby behind the proxy): every scenario green after the fixes it found. Not covered by the bench: authentication of a real Mojang account, and the permission groups on PostgreSQL. |
| **Island entities** | **Done.** A player no longer loses the mobs of an island to a failed conversion, a chunk that did not load, a stop during a save or a clone: see [World management, gameplay, security](#world-management-gameplay-security). |
| **Item component security** | **Done, on by default** (`security.item-components.enabled`). A creative client that is not an operator can no longer make the server fail a save, expel its observers or lose an item. Worth a run in your own content before raising the limits. |

## What BTC-CORE Adds

Every row below is a change this fork makes on top of its AdvancedSlimePaper base. The **Origin**
column says where the work comes from: **BTC** means it was written here, the others are ports
whose upstream is credited in [Fork Heritage](#fork-heritage) and in [NOTICE.md](NOTICE.md).
Everything listed is configurable in `btccore.yml` unless the row says otherwise.

### Threading — read this first

| | |
|---|---|
| Base threading | **Single-region.** There is not one Folia or regionised patch in this fork. |
| `dev.btc.core` code | Written against the region scheduler API (`Bukkit.getRegionScheduler()`) so it stays portable, but the server does **not** run regionised threading today. |
| Async work | Mob spawning is delegated to Paper's per-player-mob-spawn system (see below). The former async entity tracker and pathfinding hooks are gone: both touched entity and world state off their owning thread. Their replacements are opt-in (`async.parallel-tracker`, `async.async-pathfinding`): pool threads write to nothing in the world, and every change to an entity, its tracker, its path or a chunk is made on the tick thread. The tracker pool reads while the tick thread waits for it. The pathfinding pool reads while the tick goes on — live chunk sections (block and fluid states) and the mob's own state, without a lock — so a path can be stale by the time it is applied, and a search that fails gives the mob an empty path, after which it asks again. It never reads a block entity (that read promotes and removes entries in the chunk): to such a search a shulker box is a full block. |
| Parallel world ticking | `parallel-world-ticking.enabled`, **off by default, experimental, bench only**. On: each world ticks on its own thread (`TickThread.ServerLevelTickThread`), at most `threads` at once; the main thread is parked until every world is done, makes the journeys between worlds they left it, then runs connections, players and the plugin schedulers as before. A synchronous event of a world is therefore fired on that world's thread, for several worlds at the same time. `TickThread.isTickThreadFor(world, …)` answers "main thread, or the thread ticking this world". What a world thread may and may not do is listed [below](#parallel-world-ticking--rules-for-a-plugin). Not proven on a running server yet. Off = the vanilla loop, untouched. |

#### Parallel world ticking — rules for a plugin

All of this applies only with `parallel-world-ticking.enabled: true`; with it off nothing below runs.

| On the thread of a world | What happens |
|---|---|
| Blocks, entities, chunks of **another** world | Refused: logged with the stack, then `IllegalStateException` (`-Dbtccore.pwt.disable-hard-throw=true` keeps the log and drops the exception). Hop with `Bukkit.getRegionScheduler().execute(plugin, location, task)`. |
| `entity.teleport(location)` to another world, a vanilla portal, an ender pearl whose owner is in another world | Never thrown, never run there: the journey is queued and made by the main thread once every world has ticked — the same server tick — if the entity is still there and the target world is still loaded and not quarantined. `teleport` answers `true` without knowing, and says so once per call site in the log; **`teleportAsync` is the call to use**, its future completes with the real outcome. A journey made at once — from the main thread, a command, `teleportAsync` — into a world that is quarantined or left the server is refused the same way. A listener of `PlayerTeleportEvent`, `EntityTeleportEvent` or `EntityPortalExitEvent` that changes the destination to another world gets the same hand-over, before the entity leaves its world: the events of that teleport are fired once, on the thread of the world it leaves — the main thread makes the journey without firing them again, so a listener that charges for it charges once. A `/tp` run by a command block of another world than the entity's or the target's is put off whole — the move, the facing and the stop of the entity — and announces its success before the move, as vanilla does whatever the outcome. While it flies, a pearl in another world than its owner's renews its chunk ticket from its own thread: the owner's set of pearls is a concurrent one, the pearl only reads whether its owner is alive, and the advancement of an end gateway it crosses is granted to the owner by the main thread at the end of the tick. |
| Opening a menu | A player that just entered a world (login, respawn, change of world) gets no menu until it has ticked there: the request is put off, one tick at a time. The container of a block of another world than the player's is not opened at all. A menu asked for a player of **another** world (`player.openInventory(…)`, `openWorkbench`, `openMerchant`…, or NMS `ServerPlayer.openMenu`, `openHorseInventory`, `openNautilusInventory`, `Merchant.openTradingScreen`) is opened by the main thread once every world has ticked, if the player is still online: the call answers `null` without a view, and says so once per call site in the log. Ask from the player's own scheduler (`player.getScheduler()`) to get the view. `player.closeInventory()` asked for a player of another world is made the same way, at the end of the tick, without a log line: a menu its own world opens for it later in that tick is closed with it. A menu bound to a block of another world than the player's (crafting table, anvil, enchanting table, ender chest, lectern… opened through a location or a menu builder of that world) is closed at the player's next tick instead of reading that block from the player's thread; a menu opened with `force` checks no block and stays open. Vanilla already closes the open menu of a player who leaves a world. |
| `player.spigot().respawn()`, or any respawn asked on the thread of a world (a death listener that respawns at once) | A respawn takes the player out of a world, into another, and rewrites the player list: it is made by the main thread once every world has ticked, if the player is still dead and online. The call returns before the player has respawned. A respawn into a world that is quarantined or left the server — a bed there, a listener of `PlayerRespawnEvent` that chose it — goes to the spawn of the server instead, or to the overworld when the world of that spawn is refused too, and is logged (also with `world.quarantine` alone). |
| Team and waypoint updates of the scoreboard | Changed under the scoreboard lock on the calling thread; the waypoints of the other worlds are refreshed by the main thread at the end of the tick. |
| Reading the objectives, the teams or the members of a team (`getObjectives()`, `getTeams()`, `team.getEntries()`; NMS `Scoreboard.getObjectives()`, `getObjectiveNames()`, `getTeamNames()`, `getPlayerTeams()`, `PlayerTeam.getPlayers()`) | A copy taken under the scoreboard lock, not the live view: it can be walked while another world changes the scoreboard, does not follow later changes, and cannot be written (NMS code that added to `team.getPlayers()` must call `addPlayerToTeam`). This holds for every scoreboard, the one of the server and the ones a plugin made for itself (`getNewScoreboard()`, or an NMS `Scoreboard` of its own): two worlds may read and write any of them. |
| Creating, loading, unloading or closing a world (`createWorld`, `unloadWorld`, `loadWorld` of the Slime API) | Refused with the fix in the message — and from any thread that is not the main one: run it from `Bukkit.getGlobalRegionScheduler().execute(plugin, task)`. |
| `saveWorld` of the Slime API from the thread of another world | Refused with `IllegalStateException` and the fix in the message: it promises to return once the world is written and to throw what went wrong, and from there it could do neither. Run it from `Bukkit.getGlobalRegionScheduler().execute(plugin, task)`, the world's own thread or an async thread. `/swm save` from a command block of another world fails the same way. |
| `world.save()` from the thread of another world (a Slime world or not), `/save-all` of a command block | Made by the main thread once every world has ticked: the call returns before the save, `/save-all` announces it before it is made, and what the save throws is only logged (the future of `SlimeLevelInstance.save()` still carries it). A world unloaded meanwhile is not saved again. |
| Cloning a Slime world from the thread of another world | Refused, as above. Clone it from its own thread, the main one or an async thread. |
| **Waiting for another world** — `otherWorld.getChunkAtAsync(x, z).join()` (or `.get()`) | **Deadlock, and nothing can catch it**: a chunk that is not loaded yet is finished by that world's thread while it still ticks, otherwise by the main thread — which is parked until this world's tick ends, the very tick that is waiting. Never block on a future of another world from a listener: chain it (`thenAccept`) and hop back with the region scheduler, or use `teleportAsync`, which already does. The synchronous `getChunkAt` of another world is refused instead of waiting. |

#### Parallel world ticking — what a call returns when it is put off

For an extension: on the thread of a world, these calls reach into another world and are made later by the main
thread, so what they return no longer tells the outcome.

| Call, from the thread of another world | Returns | Do instead |
|---|---|---|
| `player.openInventory(…)`, `openWorkbench`, `openMerchant`… | `null`, before the menu is open | Ask from `player.getScheduler()`, which runs in the player's world and gets the view. |
| NMS `ServerPlayer.openMenu` | `OptionalInt.empty()`, as for a refused menu | Same: do not read the container id, ask from the player's scheduler. |
| `player.closeInventory()` | At once, the menu still open until the end of the tick | Ask from the player's scheduler if what follows needs it closed. |
| `entity.teleport(location)` to another world | `true`, before the journey and whatever its outcome | `teleportAsync`: its future completes with the real outcome. |
| `player.spigot().respawn()` | Before the player has respawned | Listen to `PlayerPostRespawnEvent`. |
| `saveWorld` of the Slime API | Nothing: throws `IllegalStateException` | `Bukkit.getGlobalRegionScheduler().execute(plugin, task)`, the world's own thread or an async thread. |
| `world.save()` | Before the save | `saveWorld` of the Slime API from one of the threads above: it returns once the world is written. |
| `team.getPlayers()` (NMS), `team.getEntries()`, on any scoreboard | A copy that cannot be written and does not follow later changes | Write with `addPlayerToTeam` / `team.addEntry`, read again when needed. |

### Performance — NMS hooks

Shipped as Paperweight feature patches (592 hunks over 257 files in 75 patches, as counted by
`scripts/check-btccore-patches.py`; the list is `.docs/hooks-inventory.md`, regenerated by that script), so they survive an upstream bump as patches
rather than as edits to decompiled sources.

| Hook | Origin | What it does |
|---|---|---|
| Hopper throttle | BTC | Skips hopper processing every N ticks. The phase is offset per hopper, so a server full of hoppers does not tick them all on the same tick. |
| Collision throttle | BTC | Spreads an entity's collision scan over several ticks once its **local** pushable-entity density passes a threshold. Not a server-wide or per-world entity count. |
| Light update throttle | BTC | Caps light updates per tick with an atomic counter. |
| Redstone throttle | BTC | Per-chunk redstone update limit, reset each tick. |
| Redstone compiler | BTC | Compiles a circuit once and replays it. Measured **≈4.8× faster than Alternate Current** with zero neighbour updates — see [Performance](#redstone-btc-core-compiler-vs-alternate-current). |
| Suffocation optimisation | Pufferfish | Skips suffocation checks for entities far from any player. |
| Inactive goal selector throttle | Pufferfish | Lowers goal-selector tick frequency for distant entities. |
| Projectile chunk-load limits | BTC | Per-tick and per-projectile caps on chunk loads. |
| Projectile pooling | BTC | Tracks and caps active projectiles per world. |
| Batched inventory updates | BTC | Coalesces slot packets per `(container, slot)` for one player tick. **Off by default** — the previous implementation dropped slot packets outright, this one stays opt-in until validated in game. |
| Chunk prefetch | BTC | Pre-loads a 5×5 chunk grid on player teleport. |
| Per-world tick rate | BTC | In a world with no player, the custom spawners (phantoms, patrols, cats, sieges, wandering trader) run at `empty-world-tps`; the rest of its tick is not reduced. The phase is hashed from the world name, so fifty empty islands do not all come due on the same tick. |
| World freeze at rest | BTC | `world.freeze-at-rest.enabled`, **off by default**; meant to replace the row above. A world with nothing in it — no player, no ticket holding a chunk (player, plugin, `/forceload`, portal, a load in progress), no chunk left loaded — for 100 ticks in a row does not tick at all: no `level.tick`, no `WorldTickStartEvent` / `WorldTickEndEvent`, no hand-over to its thread under parallel world ticking. It ticks again the server tick after a player or a ticket comes in; nothing is restored at wake, each server tick asks again (`WorldRest`), on the main thread before any world ticks. While frozen its game time, weather, world border, raids and scheduled functions stand still; its day clock goes on. Nothing is loaded in a frozen world, so no block and no entity misses a tick: what a chunk is owed for its absence is still what the island catch-up API replays by the wall clock when it comes back. Never frozen: the main world, and a world a plugin keeps loaded with tickets — freezing a world with loaded chunks is not done. `/btccore worlds` keeps showing the last ticks of a frozen world. Off = every world ticks every tick. May be changed while the server runs. |
| Vanilla tick suppression | BTC | Disables AI / Brain / Sensors, per world. |
| Batched recipe finalisation | BTC | Finalises recipes in one pass and honours the resend flag instead of resending the whole table. |
| Per-entity tracking range | SparklyPaper (idea, rewritten) | `performance.per-entity-tracking-range.enabled`, **off by default**. `BTCCoreAPI#setEntityTrackingRange(entity, blocks)` (1 to 512) tracks one entity at its own range in place of its type's; still scaled by `entity-broadcast-range-percentage` and capped by the viewer's view distance. Read at each tracker tick: the entity is never removed and sent again. A vehicle is tracked at least as far as each of its riders, their own override included. Not saved with the entity. Off = Paper's range, the API stores nothing. |
| AI sensor loops | Leaf (MIT) | `performance.ai-sensor-loops.enabled`, **off by default**. The player, tempting, mob and golem sensors scan with plain loops (`SensorScans`) in place of streams: same players kept, same stable order by distance, same first match, so no behaviour changes. Off = Mojang's streams. Not ported because they change an observable result: Leaf's goal selector (priority order in place of insertion order), brain collections, entity activation, and Petal's reduced sensor work. |
| Simple farm checks | SparklyPaper (idea, rewritten) | `performance.simple-farm-checks.enabled`, **off by default — changes gameplay**. A crop, stem or pitcher crop reads the one block under it: `moist-growth-speed` (5.0) on moist soil, `dry-growth-speed` (2.0) otherwise, whatever grows around it. Moist farmland no longer searches for water on its own tick; it is looked at when the crop on it ripens or the stem bears a fruit, and dries in one step if unwatered. Dry farmland is moistened when watered and falls back to dirt when bare. Same Bukkit events; Paper's `tick-rates.dry-farmland` still applies. Off = Paper's ticks. |
| Network lot | Paper PR 10172, Velocity (via Gale), SparklyPaper (idea), Purpur, Canvas — all as carried by Leaf | `performance.network.*`, one key per element, **all off by default**: `lazy-non-flush-packets` (a packet sent without flush does not wake the Netty thread), `fast-varint` (VarInts of 3 bytes and more in one or two buffer calls, same bytes), `skip-unchanged-motion` (no distance computed when the velocity object is the one last sent, same packets), `skip-empty-entity-moves` (the relative move that moves and turns nothing is dropped), `filter-entity-motion` (velocity sent only for an explicit change, a glider, a moving item and the `always-send` types — **visual risk**, check custom projectiles first). The packet object stays shared and each connection encodes it: no encoded bytes are reused. |
| Spread latency updates | Gale (GPL-3.0-only), from Purpur (MIT), as carried by Leaf | `performance.network.spread-latency-updates`, **off by default**. Vanilla sends every player the latency of every player it can see once per 601 ticks, all in the same tick (players × players entries at once). On: a player is served in the tick of its place in the list — the same packet, as often, one player per tick up to 601 players (`LatencySpread`). A player whose place moves within a period may be served twice or wait one period more. Off = Paper's loop. May be changed while the server runs. |
| Shared chunk packets | BTC; idea from SteelMC's per-tick cache and Minestom's `CachedPacket` | `performance.network.shared-chunk-packets`, **off by default**. Each tick a world sends chunks to its players one after the other; vanilla builds one chunk packet per player and per chunk. On: within that pass, players sent the same chunk share one packet object, built for the first of them (`SharedChunkPackets`). Never for a player Anti-Xray rewrites the packet for, never for a send made outside the pass (`refreshChunk`, a plugin), and nothing is kept past the pass. Plugins run between two players of the pass (`PlayerChunkLoadEvent`, `PlayerChunkUnloadEvent`, a chunk that loads): a chunk that changes then (`LevelChunk#markUnsaved`) is dropped from the pass and built again for the next player; a write that does not mark its chunk as to be saved is not seen. Each connection still encodes the packet into its own buffer, where CraftEngine and packetevents rewrite it; **do not enable with a plugin that writes into the NMS packet object itself**. Off = one packet per player. May be changed while the server runs. Not done: packets kept across ticks, packets built off the tick thread, bytes encoded once for all. |
| Piston shape cache | Lithium (LGPL-3.0-only), as ported by Leaf | `performance.piston-shape-cache.enabled`, **off by default**. Each time an entity asks what it may collide with, vanilla joins the shape of the base of a retracting piston with that of its head on the way back. On: for a piston of vanilla facing the way it moves, its head at one of the three offsets it stands at, the result is one of 18 shapes built once with the calls vanilla makes (`PistonShapes`). An extending piston, a moved block, any other offset or facing: the vanilla path. Off = vanilla. May be changed while the server runs. |
| Raytrace culling | BTC tracking; rays by `occlusionculling` (LogisticsCraft, MIT) | `performance.raytrace-culling.enabled`, **off by default — visual risk**. An entity behind opaque blocks is not tracked for the player who cannot see it. Each world keeps an index of its opaque blocks (up to `sections-per-tick` sections asked for and not indexed yet read per tick, changed blocks written as they change, a quarter of `sections-per-tick` indexed sections — at least one — read again per tick in turn, the sections of a chunk dropped when it is unloaded); every `interval-ticks` the eye of each player and the boxes of the entities within `range` blocks are copied, and worker threads (`threads`) cast the rays on those copies and the index only. Whatever cannot be decided is visible: a block the index does not know, an entity past the range or with a box side over 8 blocks, a scan that fails, and a scan taken more than 3 × `interval-ticks` ago — workers that run late show entities, they do not leave them hidden. Never hidden: the `always-visible` types (players, bosses, display entities), an entity that glows, shows its name, rides or is ridden. Known limits: the eye is what looks, not a third-person camera; a model larger than its entity's box. Off = no index, no set, one boolean test in the tracker. Needs a restart. |
| Autosave spread | Canvas (GPL-3.0) | `world.autosave-spread`, **off by default**. Vanilla makes the full autosave of every world on the same tick, so many Slime islands are copied at once. On: each world keeps one full save per period, at its own phase drawn when it is created. Measured on 13 worlds: 10–20 ms on the shared tick, against 1 world per tick with the key. Measure on your own islands before turning it on. |
| Join chunk ticket | Leaf, from Paper#11398 | `performance.join-chunk-ticket.enabled`, **off by default** (`ticks`: 100). A joining player's chunk is loaded, dropped and loaded again; on, it is held for `ticks` ticks. Matters when many players arrive at once. |
| Chunk-load guards | Leaf, from Paper#11175, MultiPaper (via Gale) and Airplane | `performance.chunk-load-guards.*`, **all off by default**: `zombie-reinforcements`, `phantom-spawns` (an unloaded chunk counts as "not there" instead of making the tick wait for the disk) and `projectiles.enabled` (`max-per-tick` 10 loads per world, `max-per-projectile` 10 — **changes gameplay** at the edge of loaded land). |
| Minecart limit per chunk | Scissors-ASP (GPL-3.0) | `performance.minecarts.limit-per-chunk.enabled`, **off by default** (`max`: 100). A new minecart is refused in a chunk that already holds `max`; those that exist stay, with their cargo. Meant for the crowd of minecarts that left a server at 20 TPS. |
| Vehicle collision budget | Scissors-ASP (GPL-3.0) | `performance.vehicle-collisions.bound-work.enabled`, **off by default** (`max-candidates` 16, `max-scan-steps` 256). A boat or a minecart looks at a bounded number of entities per tick; beyond it, crowded vehicles pass through each other. Nothing is removed. |

### Performance — dynamic and async

| Feature | Origin | What it does |
|---|---|---|
| DAB (Dynamic Activation of Brain) | Pufferfish | A 20-tick task enables/disables entity AI by player proximity. |
| Particle / sound / BetterHUD culling | BTC | Distance-based packet filtering. |
| Async mob spawning | Leaf | Delegated to Paper's per-player-mob-spawn system. |
| Parallel entity tracker | DivineMC (from Petal) | `async.parallel-tracker.enabled`, **off by default**. A pool works out, read-only, which entities gained or lost a viewer; the tick thread waits for it, then runs Paper's own tracker code for those entities and sends every packet itself. Off = Paper's tracker, untouched. |
| Async pathfinding | Petal, Kaiiju (via Leaf) | `async.async-pathfinding.enabled`, **off by default**. The tick thread prepares the request and applies the path; only the A* search runs on a pool (`threads`, 0 = a quarter of the cores), and a request replaced in the meantime is dropped. A full pool, a plugin reading a `PathResult`, or a caller that cannot wait gets the search done on the spot. Frogs, turtles, axolotls, drowned, sniffers and creakings keep the vanilla search, as does any mob whose class redefines `onPathfindingStart` or `onPathfindingDone`. Off = vanilla search on the calling thread; the only difference is that a walking mob's fall distance and step height are read once when the search starts instead of during it. |
| Async player data save | Nitori (via Leaf) | `async.player-data-save.enabled`, **off by default**. The saving thread encodes the player; `<uuid>.dat` is written on two worker threads, in order for each player, as a temporary file forced to disk before it replaces the last good one (kept as `.dat_old`), so a save cut short never leaves a truncated file. A queued save lands before that player is read again, before a `player-data-backup` copy of the same file, and before the server stops (30 s drain). Off = vanilla save on the calling thread, untouched. |
| Parallel world ticking | DivineMC (from SparklyPaper) | `parallel-world-ticking.enabled`, **off by default, experimental** — see [Threading](#threading--read-this-first). One thread per world behind a barrier (`threads` worlds at once, 0 = half the cores); the tick still lasts as long as the slowest world, so it only pays when several worlds are expensive at the same time. Unlike DivineMC the barrier waits for every world and reports every one that threw, mid-tick chunk tasks keep running, each world thread serving its own world, and a journey between two worlds is made by the main thread after the barrier instead of on a world thread. Statics that pass a value down a call are thread-local, the chest-lock notification and the contents of command storage are no longer shared between world threads, and the random sources worlds share no longer throw. Read once at startup. |
| World tick events | SparklyPaper (idea, rewritten) | `WorldTickStartEvent` / `WorldTickEndEvent` (`dev.btc.core.event.world`), fired around each world's tick on the thread that ticks it, whether parallel world ticking is on or off; nothing is created when nobody listens. |
| One player-file read per connection | BTC | Vanilla reads `<uuid>.dat` twice while a player connects (spawn position, then the player itself). The second read is skipped while the file is still the one read first (same modification time, size and file key); a file saved in between, a `.dat_old` fallback or an offline-UUID file is read again as before. No option: what is read and written is unchanged. |
| Vanilla statistics in PostgreSQL | BTC | `stats-sql.enabled`, **off by default** (restart to change). One JSON document per player in `<prefix>player_stats`, shared by the servers of a network, so a statistic follows the player from one server to the next. A player's row is held under a lease with a fencing token: the login waits for the previous server to let go (`handoff-wait-ms`, then takes the row over or stays on its file), and a server that lost its lease can no longer write the row. The database is only reached from the layer's own threads: read while the spawn is prepared (the player comes in on its local file after `load-timeout-ms`), written in batches (latest document of each player), flushed ahead of the batch when the player leaves, drained when the server stops. Database down: statistics go to `stats/<uuid>.json` with a `.pending` marker and are merged back, highest value of each counter, once it answers (a counter reset during the outage comes back). Credentials come from `BTC_STATS_DB_HOST/PORT/NAME/USER/PASSWORD` through `${env:NAME}`; an unset variable keeps the layer closed and is named in the log, a value never is. `/btccore stats-sql status` and `migrate [--merge]` (imports the `.json` files, which are only read). Not wired for offline players: Bukkit `OfflinePlayer` statistics read the local `.json` and write it with a marker, merged at that player's next login on that server. Off, or `zero-features.stats: true` = vanilla files, untouched. |

Measured effect of the whole stack under load is in [Performance — Measured](#performance--measured):
**220 → 33.8 ms MSPT** with 50 players on 50 islands.

### Zero Features

Strip vanilla content or disable vanilla mechanics outright. All BTC.

| Feature | Scope | Behaviour |
|---|---|---|
| Recipes | **Server-wide** — ignores the `worlds` list | Loads zero vanilla recipes, system stays functional. Plugin and non-`minecraft` datapack recipes still work. |
| Advancements | **Server-wide** — ignores the `worlds` list | Same contract as Recipes. |
| Stats | Server-wide | Hard disable: nothing tracked, loaded or saved. |
| Light engine | Per-world (`worlds` patterns) | — |
| Void generator | Per-world | — |
| Collisions | Per-world | — |
| Cramming | Per-world | — |
| Block updates | Per-world | — |
| Sleep tick | Per-world | — |

> Recipes and Advancements act on a single server-wide registry. Listing worlds for them has no
> effect — that is the registry's shape, not a bug.

### World management, gameplay, security

| Area | Origin | Contents |
|---|---|---|
| SlimeWorld | AdvancedSlimePaper | Native SRF, MySQL / Redis / Mongo / File backends, instant instancing, per-world game rules, `copperFade`. Pruning (`pruning: aggressive`, the default): a chunk that holds nothing but air is left out of the file, loaded or not, unless it holds a block entity, an entity, a chunk PDC value or any other plugin data in its `extra`. **Known limit:** a biome painted on a chunk of air that is pruned is lost with it — the chunk comes back with the world's default biome; set `pruning: never` on a world whose empty chunks carry custom biomes. |
| World quarantine | BTC | `world.quarantine.enabled`, **off by default** (restart to change). A Slime world whose tick throws no longer stops the server: the other worlds finish their tick, the world gets its own crash report (`crash-reports/crash-<date>-world-<uid>.txt`), stops ticking, has its players moved to the default world (or kicked) and is unloaded — after one save (`save-before-unload`, on by default), never after an `Error`. The server still stops for the default world, a world that is not a Slime world, an out-of-memory or internal JVM error, more than `max-per-minute` quarantines in a minute, or a world that cannot be emptied or unloaded. A teleport into a world that is quarantined, or that left the server, is refused and logged (`teleport` answers `false`). Works with parallel world ticking on or off. Off = the first world that throws stops the server, as in vanilla. |
| World metrics | BTC | `world.metrics.enabled`, **off by default** (restart to change). On: each world times its own `level.tick` — average and worst of the last 600 ticks — and notes the chunks, entities and players it held at its last tick, without allocating; `/btccore worlds [count]` lists the costliest worlds first (`world.metrics.top`, 50 at most), with replies set in `world.metrics.messages`. Works with parallel world ticking on or off: each world is written by the thread that ticks it. Off = nothing is measured, one null check per world tick. |
| World leak diagnostic | BTC | `world.leak-diagnostic.enabled`, **off by default**. On: a world that leaves the server is followed through a weak reference, which keeps nothing alive; `check-after-seconds` (300) later, if it is still in memory, one warning is logged for it — once per world — with its age and the garbage collections run since its unload. `/btccore leaks [count]` lists the unloaded worlds still in memory, the oldest unload first (50 at most, as without a count), with replies set in `world.leak-diagnostic.messages`. Still in memory is not a proven leak: no collection is forced, the collector may not have got to it; a heap dump tells what holds it. At most 512 unloaded worlds are followed. Off = nothing is followed. |
| Entity census | BTC | `world.entity-census.enabled`, **off by default** (restart to change). On: each world counts its loaded entities by category and by type as they start and stop being tracked — spawned, loaded with their chunk, arrived from another world; removed, unloaded, gone — so a plugin reads a count without walking the world: `BTCCoreAPI#getEntityCount(world, category)` and `getEntityCount(world, type)`, from any thread. A plugin may cap a category in a world with `setEntityCap(world, category, cap)`: once the count has reached the cap, the spawns that bring a new creature into the game (natural, spawner, trial spawner, breeding, egg, spawn egg, slime split, reinforcements, portal, jockey, patrol, raid, village, trap) are refused before their event is called, as a cancelled event would refuse them — the refused entity, the mount made for it and its riders are discarded together, so no rider is left without a mount and no raider enrolled without being added; a mount that lived in the world before the spawn (the chicken a baby zombie climbs on) stays; a natural spawn is refused before the mob is made, and a breeding (animals, foxes, villagers) is refused before the parents are aged and rewarded; what a plugin or a command spawns, a conversion, a bucket, a pet leaving a shoulder or a journey between worlds always comes in. Entities already there stay. No cap is set unless a plugin sets one, and caps are not saved. Works with parallel world ticking on or off: each world is written by the thread that ticks it. Off = nothing is counted or refused, the API answers `-1`, one null check per entity that comes, goes or spawns. |
| Slime save: encoded sections kept | BTC (idea of a per-chunk dirty flag: Pumpkin; nothing ported) | `slime-world.save.reuse-encoded-sections`, **off by default** (may be changed while the server runs). On: a section of a chunk the world holds unloaded keeps the bytes of its block states and of its biomes once a save has encoded them, and the next saves write those bytes again — the two tags are immutable and a write replaces the section object, so no dirty flag is needed and none can be missed. Light, heightmaps, block entities, entities, `extra` (plugin data, chunk PDC), POI and ticks are encoded at every save, as before; nothing is taken from the bytes of the file read. Same file, byte for byte. Also on: a loaded chunk that the aggressive pruning looks at is encoded once per save in place of twice. Loaded chunks are still encoded at every save. Memory: about the size of the two encoded tags per stored section saved once — 2 to 4 KB for a mixed section, about 60 bytes for a uniform one. Off = every tag encoded at every save. |
| Slime save: shutdown side by side | BTC | `slime-world.save.parallel-shutdown`, **off by default**. On: at shutdown the leased Slime worlds are snapshotted by the main thread one after the other and written side by side by the four saver threads, at most four snapshots held at once, each save under its own lease generation and waited for until it ends, as the save of one world after the other is (a failed world is logged by name): a lease is never released under a save still running. Off = one world after the other, as before. |
| Island entities | BTC | Nothing here is behind an option: each one fixes a way an island lost mobs or failed to save. A chunk whose conversion throws at unload keeps its last known copy, with its mobs, and the unload batch goes on. An entity that cannot be saved keeps its last known state, restored **without what carries items** (so nothing is duplicated) and logged in full; a block entity that cannot be saved stays empty rather than getting its old content back. The entities of a chunk whose entity data was never loaded are written when it unloads. A chunk that fails to load never gets the empty chunk served in its place stored over the real data. A string of an entity or of a block entity over 65 535 bytes no longer fails the save of the whole world. A Slime world keeps its game time across loads (villagers restock). A cloned island model gets its own entity UUIDs, and the links inside the clone (passengers, leashes, owners) follow. |
| Slime world files | BTC | A world is never read, migrated or overwritten while its last save is still being written, and a stop waits once, for all worlds together, for the saves still in flight before the leases are released. The file loader writes beside the world and moves the file into place, so a stopped write never leaves a truncated world, and removes at start the temporary file a crashed save left. `deleteWorld(loader, name)` ([API](#btc-apis)) waits for the last save, so a deleted island does not come back when that save lands. `SlimeWorldInstance#getPersistentDataContainer()` returns the container that is saved (ASP #177). |
| Stable world UUID | ASP #164 (Szybks) | `world.stable-uuid`, **off by default** (restart to change). A Slime world gets a UUID derived from its name instead of a new random one at each load, so it keeps it across unloads and restarts. It changes what `World#getUID()` returns: what a plugin saved under the old random UUID of a Slime world is no longer found. Turn it on only after checking the plugins that store a world UUID. |
| World difficulty | BTC | Game worlds get an explicit difficulty instead of the API default `peaceful`. An entry of `worlds.yml` without `difficulty` keeps running on `peaceful`, and the admin is told, world by world, in the log. |
| Item component security | BTC; bounds from Scissors-ASP (GPL-3.0) | `security.item-components.*`, **on by default**, wherever an item is stored, read, sent by a client or sent to one. A component that goes over a limit (depth 32, 16 384 nodes per component, 65 536 per item, strings, and for a client the bytes: 65 536 per component, 262 144 per item and per set of boxes) is removed — the item stays — and the console says which one, once a second at most, then a summary once a minute. A client item weighs at most 256 KiB, a too heavy equipment packet goes slot by slot, so a few heavy items worn together expel nobody. A string over 65 535 bytes of modified UTF-8 is over the budget. A shulker box, a bundle, a crossbow over their budget are stripped instead of failing the save and the send; a bundle that would push a shared carrier over is refused, a shulker's content is dropped at the break, and a removed carrier goes to `btc-quarantine/`. Nested boxes cost linear work. `enabled: false` turns the measure off, `measure-on-network-encode: false` only the cost on every send. |
| Creative slots | BTC | An item of the server that a creative client put back without a component it could not send is not destroyed: the server keeps its item against the one the client sends and shows a slot again at a bounded rate (`creative-resend-bytes-per-second`, 1 MiB a second per player), and an item let go without being put down (inventory closed, 30 s, death, another world or mode) goes back to a free slot, else to `btc-quarantine/` (`creative-quarantine-per-minute` 4, `quarantine-max-mib` 256), else waits in memory. Nothing passes from creative to survival. `CreativeSlotGuard` and `CreativeCarry`. |
| Anti-exploit fixes | Scissors-ASP (GPL-3.0) | A stack above the maximum of its item is brought back to it instead of being lost. Equipment a player cannot see (non-finite attribute modifiers, items made for the body or saddle slots, with `security.unsafe-equipment.block-animal-slots` **true**; `restrict-camera-overlays` **false**) is refused, and a player who already carries one is repaired. An item attack no longer bypasses invulnerability and an instant health or damage effect saturates instead of overflowing (the "death potion"); `security.instant-potions.max-amplifier` caps the level of custom instant effects, **255 = no cap by default**. An entity that is not a player with the UUID of a joining player is discarded instead of cast to a player. `security.command-nesting.enabled`, **off by default**, stops brackets and braces at `max-depth` (64) instead of Paper's 512. A debug stick used on many blocks keeps its state under the budget. |
| Containers | Xymb (MultiPaper 0274), Canvas (GPL-3.0) | A container tied to a place (chest, furnace, merchant) is closed when its player is teleported or gets in a vehicle, a trade ends and the items are given back; a menu a plugin opened stays open. The join teleport is measured from the join position. |
| Command tree | BTC | The command tree sent to a client is built without hashing the live tree and is closed on the client tree: no server node is reachable, a redirect never leads past the filter (including under `/execute … run`). The races of the tree under parallel world ticking are fixed. |
| Bedrock | BTC | Sentinel reads the platform from Floodgate only (never from a name, prefix or UUID) and gives each of its 14 checks one Bedrock treatment, as `thresholds.*` and margin keys of `anticheat.yml`. The `btc:bedrock` channel sends a toast to Bedrock players through the Geyser extension (`/btcbedrocktoast <player> <title> <content>`, `btc.bedrock.toast`): sealed with HMAC-SHA256 from `plugins/BTCCore/bedrock-channel.key`, never sent to a Java player, closed without the key, or on POSIX when the key is readable by group or others. |
| Game rules | BTC | Rules are applied with the owning `ServerLevel`, so callbacks like `locator_bar` actually fire. Passing `null` writes the value but leaves cached rules on their old setting. |
| Controllable minecarts | Purpur | WASD control, configurable speed. |
| Elytra kinetic damage toggle | Purpur | — |
| No item cooldown in creative | Purpur | — |
| Sentinel anticheat | BTC | Movement envelope, async reach/velocity validation, ghost hitbox caching, 6 deterministic exploit checks, op lock, sanctions (with the player's name) shared with BTC Velocity's admission shield. `observe` by default. |
| FreedomChat | Port | Chat reporting prevention. Clients that send no profile public key can chat. |
| CPS limiting, combat log, reach validation, exploit logging | BTC | — |
| Maintenance mode, join queue, teleport warmup, vanish levels, player data backup | BTC | — |

> **Slime worlds — three changes that are not behind an option** (they fix defects that existed
> without parallel world ticking). A chunk that loads takes its own copy of the light of the stored
> chunk instead of sharing it; its extra data is one concurrent map, the same for the stored chunk
> and the loaded one, so that what a plugin writes there at any moment (CraftEngine through FAWE,
> while the chunk loads) is kept and never met half-written. `SlimeWorld.clone()` of a loaded world
> copies what a save would write, on the thread that owns the world (the main thread when called
> from an async one): the clone carries the world's current persistent data and none of the chunks a
> save prunes, and it is refused off the main thread while the server stops — a clone already
> waiting for the main thread when the stop begins gives up within a second instead of waiting for
> good, and one the main thread has not served after ten seconds is logged.
> `SlimeWorld.getChunkStorage()` returns a detached copy, no longer the live table. Also not behind
> an option: a Slime world whose close throws at unload still gives its lease back, and with
> `world.quarantine` on a refused save is an `IOException`, as the API declares.

> **Silk-touch spawners are not provided here.** The patch that claimed them targeted
> `net/minecraft/data/loot/packs/VanillaBlockLoot.java`, which is datagen and never runs at server
> boot — it could not have had any effect, and has been removed. The feature is served by
> TypeWriter-EnchantmentCreatorExtension (`SpawnersSilkTouchActionEntry`).

### BTC APIs

All BTC. These are the reason `dev.btc.core:api` is published — see [Developer API](#developer-api).

| API | What it gives a plugin |
|---|---|
| **Visual API** | Packet-based display entities and virtual inventories, dispatched via the entity scheduler. `spawnDisplay` / `updateDisplay` / `destroyDisplay` for the typed handle-based path; `spawnAsyncDisplayEntity` / `updateAsyncDisplayEntity` / `destroyAsyncDisplayEntity` and `sendAsyncVirtualInventory` for the raw packet path (0 MSPT). The typed API allocates collision-resistant virtual IDs, never registers an entity in a world, and lets the client interpolate transformations. Legacy string-based methods remain for migration. |
| **Island catch-up** | `activateIslandAsync` resumes a loaded island off the region thread, then schedules each owned chunk on its owning region thread. `resumeIslandChunkAsync` resumes a single chunk with a persisted per-chunk cursor — the window is never widened and neighbours are never loaded. Both are `default` methods: a plugin built against the older API still resolves. |
| **BlockValueCache** | Per-chunk cache for fast island level computation (BTC Sky), with registry-key block value lookup. |
| **Custom events** | `PreDamageCalculationEvent` (before armour/enchant, cancellable, base damage modifiable) and `EntityTargetPlayerEvent` (cancellable). `PlayerCellChangeEvent`: fired right after a `PlayerMoveEvent` that was let through when the player stands in another block, with both blocks as integers and `changesChunk()`, `changesColumn(side)`, `changesCell(side)` for larger cells — the event for a listener that only cares where the player stands. No option: while no listener is registered a move costs one static call and nothing is allocated. Not fired by a teleport or a change of world; not cancellable. A listener may teleport the player: the move ends there, as it does for a listener of `PlayerMoveEvent`. No spatial index of zones yet: a listener still does its own lookup, once per block in place of once per packet. |
| **Block overlay** | `BlockOverlayAPI`: blocks shown to one player only, served by the server itself — they survive chunk resends, vanilla updates on a covered cell are rewritten for that player, and interactions fire `PlayerOverlayBlockInteractEvent` without touching the world. See [API.md](API.md#blockoverlayapi-devbtccoreapioverlay). |
| **Server-driven mining** | `BreakSpeedProvider` / `ServerDrivenBlocks` (`dev.btc.core.api.mining`): a plugin sets the break speed of a block per player, and the server drives and finishes the dig of the listed blocks itself — custom hardness for crops and custom blocks without client prediction flicker. |
| **Resend chunk biomes** | `resendChunkBiomes(world, chunkKeys)` resends the biomes of loaded chunks to the players tracking them, the vanilla `/fillbiome` path; never loads a chunk. Since `26.3.build.6-alpha`. |
| **Delete a world** | `deleteWorld(loader, worldName)` on the Slime API, since `26.3.build.7-alpha`: deletes a world from its loader after waiting for its last save, so the file cannot come back. Blocking I/O: call it off the main thread, once the world is unloaded. See [API.md](API.md#slimeworld-api-cominfernalsuiteaspapibtccoreapi). |
| **Runtime contract** | `BTCCoreBuild` exposes the server build identity; `BTCCoreContractCheck` fails loudly at bootstrap if the plugin is running on a BTC-CORE it was not built against. |

### The BTCCore plugin

One runtime plugin, one lifecycle. The former `bridge-plugin` module (`BTCBridge`) has been folded
into `:plugin`, which now ships as **`btccore-plugin`**.

| | |
|---|---|
| Plugin name | `BTCCore` (was `ASPaperPlugin`) — look it up by that name |
| Jar | `plugin/build/libs/btccore-plugin-<version>.jar` |
| Replaces | `asp-plugin-*.jar` **and** `BTCBridge*.jar` — remove both, keeping them loads the same runtime twice |
| Contains | SlimeWorld runtime, BTC Core modules, the BTCVelocity `btc:bridge` client |
| Config | `plugins/BTCCore/config.yml`, created on first start |

## Configuration

All configuration files are generated on first server start; changes require a restart.

### `btccore.yml` (server root)
Central config for every BTC Core feature. Auto-generated on first run from a fully
**annotated template** — each option carries an inline English comment explaining what it does.
Grouped by category: `world`, `portals`, `zero-features`, `vanilla-content`, `slime-world`, `async`,
`parallel-world-ticking`, `dab`, `performance`, `security` (item components, unsafe equipment, instant
potions, command nesting; Sentinel anti-cheat has its own `anticheat.yml`), `freedom-chat`,
`spam-limiter`, `packet-limiter`, `rpg`, `mining`, `join-queue`, `qol`, `stats-sql`, `maintenance-mode`.

New keys since `26.3.build.2`, with their default (an option that changes behaviour is `false`;
the keys that close a defect or bound what a client sends are on):

| Key | Default |
|---|---|
| `world.stable-uuid` (restart) | `false` |
| `world.autosave-spread` | `false` |
| `performance.join-chunk-ticket.enabled` / `.ticks` | `false` / `100` |
| `performance.chunk-load-guards.zombie-reinforcements`, `.phantom-spawns`, `.projectiles.enabled` | `false` |
| `performance.minecarts.limit-per-chunk.enabled` / `.max` | `false` / `100` |
| `performance.vehicle-collisions.bound-work.enabled` | `false` |
| `security.item-components.enabled`, `.measure-on-network-encode` | `true` |
| `security.item-components.untrusted-max-item-bytes`, `.creative-resend-bytes-per-second`, `.creative-quarantine-per-minute`, `.quarantine-max-mib` | `262144`, `1048576`, `4`, `256` |
| `security.unsafe-equipment.block-animal-slots` / `.restrict-camera-overlays` | `true` / `false` |
| `security.instant-potions.max-amplifier` | `255` (no cap) |
| `security.command-nesting.enabled` / `.max-depth` | `false` / `64` |

### `config/BTCCore/slimeworld-config.yml`
Default **GameRules applied automatically when a Slime World loads** — globally, per world, or
per pattern. Priority (later overrides earlier): `default` → pattern → exact world name.

```yaml
default:
  randomTickSpeed: 3          # applied to every slime world
worlds:
  spawn:                      # exact world name
    doMobSpawning: false
    keepInventory: true
  "lobby*":                   # prefix — worlds starting with "lobby"
    doDaylightCycle: false
  "*_pvp":                    # suffix — worlds ending with "_pvp"
    keepInventory: false
  "regex:^plot_[0-9]+$":      # full Java regex (prefix the pattern with "regex:")
    mobGriefing: false
```

World matching is case-insensitive. Rule names are the vanilla GameRule IDs
(`keepInventory`, `randomTickSpeed`, `doDaylightCycle`, `doMobSpawning`, `mobGriefing`, …);
boolean rules use `true`/`false`, numeric rules use a number.

### Other files
- `anticheat.yml` — Sentinel: the `thresholds.*` of the timer, speed, fly, reach and teleport-arrival
  checks (the former constants are the defaults) and one Bedrock margin per check, movement envelope, reach, the 6 deterministic exploit checks
  (`exploits.multi-target|slot-swap|unknown-window|closed-window|wall-hit|tick-end-flood`, `off`/`observe` only),
  `mechanics.save-alignment` (`off`/`observe` only: refusing an unaligned unload would need the players
  saved on the threads that own them, which is not a one-line change), and `admin.op-lock` (`off` by
  default; `observe`/`enforce` keep every op inside an allowed list of UUIDs, console and RCON are never
  blocked; a player's command line is read through the server's command tree, so `/execute ... run op|deop`,
  `/return run op|deop` and aliases count as an op command, `/execute run say run op` does not).
  `exploits.tick-end-flood.burst` (default 40) bounds the client-controlled tick ends with a token bucket:
  `burst` credits; a silence of 250 ms or more with no packet at all from the client gives one more per
  server tick (at the current `/tick rate`) of its length, up to `burst`, so the backlog of a freeze up to
  2 s passes, while time spent sending packets refills one credit per 9/10 of a server tick up to
  min(`burst`, 10) (jitter allowance: the server reads tick ends in batches), a silence never being counted
  twice; a client sending tick ends more than ~11 % faster than it ticks runs dry; in `observe`
  the excess ends no tick and is journaled, in `off` every tick end ends a tick (the old
  `max-per-server-tick` key is removed from the file on load). closed-window uses the container id of the
  client's close packet and the one the server closes for it: a packet naming another id than the open one
  is journaled as a close mismatch and the open one counts as closed by the client, unless the server opened
  it less than min(shortest measured round trip of the session + 100 ms, 300 ms) ago on its own clock, the
  client has ended no tick since, and the packet names the menu opened before it or the inventory (a menu replaced while the packet was in flight; the opens come from
  `ServerPlayer#initMenu`). wall-hit casts one ray to the nearest point of each box the target occupied and,
  only when all are blocked, 7 more per box (centre, top, eye height, near-face corners): a half-buried mob or a
  target past a step edge is not a wall hit. Known limits: Geyser / `client_tick_end` and the `slot-swap` order
  are not covered; `speed` can journal entity pushing at a crowded spawn (0.25 moved for a 0.19 bound).
- `plugins/BTCCore/chat-guard.yml` — chat guard (rate, repetition, caps, unicode, similarity, advertising,
  words). Global `mode: observe`, `words` off with empty lists. `rules.advertising.strong-tlds` (default
  com, net, org, io, eu, xyz) lists the TLDs read as an address when a space splits the dot at the end of a
  message (`monserveur. com`); other TLDs need a path or a port (`discord. gg/x`), so `nice. gg` stays prose.
  Run it in `observe` first and review the journal before `enforce`. The journal (`btc.chatguard.journal`) goes to its own
  rolling file `logs/chatguard/latest.log` (rolled daily to `yyyy-MM-dd-N.log.gz`, kept `journal.retention-days`, 90 by default) and
  not to the main log.
- `/paper reload` re-applies the packet limiter of `btccore.yml` (per-type overrides included) over Paper's.
- Player-facing texts of the fork go through `PlayerTextProvider` (API `26.3.build.5-alpha`); the Typewriter
  Translate extension serves them in 8 languages, otherwise the built-in English texts are used.
- `purpur.yml` — Purpur gameplay options.

## Commands

| Command | Permission | Description |
|---------|------------|-------------|
| `/btccore debug` | btccore.admin | Display all feature statuses |
| `/btccore stats-sql status` | btccore.admin + btccore.admin.stats-sql | State of the SQL statistics layer (never its credentials) |
| `/btccore stats-sql migrate [--merge]` | btccore.admin + btccore.admin.stats-sql | Import the local statistics files into PostgreSQL; one migration at a time |
| `/btccore worlds [count]` | btccore.admin | What each world costs, the costliest first (`world.metrics`) |
| `/btccore leaks [count]` | btccore.admin | Unloaded worlds still in memory, the oldest unload first (`world.leak-diagnostic`) |
| `/sentinel check <player>` | sentinel.admin | Check anticheat violations |
| `/sentinel notify` | sentinel.admin | Toggle real-time alerts |
| `/chatguard status\|reload\|test <message>` | btc.chatguard.admin | Chat guard state, reload, dry-run verdict |
| `/ping` | - | Check your ping |
| `/uptime` | - | Check server uptime |

## API

```java
// Zero Features
// true only when the whole recipe subsystem is off; the vanilla-only purge is
// btccore.yml -> vanilla-content.purge-recipes.
//
// That purge spares 31 recipes by default (vanilla-content.preserve-special-recipes):
// leather and wolf-armor dyeing, tipped arrows, fireworks, tool repair, book and banner
// duplication, map extending, shield decoration, decorated pots. Their behaviour lives in
// server code and the Bukkit API exposes no constructor for them, so dropping them is
// irreversible — no plugin can put them back. Add your own exceptions with
// vanilla-content.preserve-recipes.
boolean noRecipes = BTCCoreAPI.isZeroFeatureEnabledFor("recipes", worldName);

// Block Value Cache
double val = BTCCoreAPI.getChunkValue(level, chunkX, chunkZ);

// Combat
boolean inCombat = BTCCoreAPI.isInCombat(player);

// DAB Exemption — force entity to always tick AI
api.setEntityAlwaysTick(bossEntity);
boolean alwaysTicks = api.isEntityAlwaysTick(entity);

// Entity census (world.entity-census.enabled) — a count without walking the world, -1 when off
int cows = api.getEntityCount(world, EntityType.COW);
int monsters = api.getEntityCount(world, SpawnCategory.MONSTER);
api.setEntityCap(world, SpawnCategory.ANIMAL, 60); // natural, spawner, breeding... refused at 60; below 0 clears

// MSPT — throttle async tasks under load (threshold comes from btccore.yml)
if (api.getCurrentMspt() > api.getMsptThreshold()) { // back off
    return;
}

// Visual API
BTCCoreVisualAPI.getInstance().spawnAsyncDisplayEntity(player, id, uuid, loc, "item", transform);
BTCCoreVisualAPI.getInstance().updateAsyncDisplayEntity(player, id, newLoc, newTransform);
BTCCoreVisualAPI.getInstance().destroyAsyncDisplayEntity(player, id);

// PlayerCellChangeEvent — once per block walked, not once per move packet
@EventHandler
public void onCell(PlayerCellChangeEvent event) {
    if (!event.changesChunk()) return; // or changesColumn(32), changesCell(8)
    regions.update(event.getPlayer(), event.getToX() >> 4, event.getToZ() >> 4);
}

// PreDamageCalculationEvent — intercept damage before armor calculation
@EventHandler(priority = EventPriority.LOW)
public void onPreDamage(PreDamageCalculationEvent event) {
    event.setBaseDamage(event.getBaseDamage() * 1.5); // 50% more damage
}
```

See [API.md](API.md) for full documentation.

## Structure

```
├── aspaper-server/    # Server fork + BTC Core code (dev.btc.core.*) + minecraft-patches
├── aspaper-api/       # Paper API fork (generated from paper-api + ASP patch)
├── api/               # Public API (BTCCoreAPI, BTCCoreVisualAPI, events)
├── core/              # SlimeWorld core logic (serialization, skeleton)
├── plugin/            # BTCCore plugin (listeners, commands, bootstrap, btc:bridge client)
├── loaders/           # SlimeWorld backends: MySQL, Redis, Mongo, File, API
├── importer/          # World importer
├── build-data/        # Access Transformers (aspaper.at)
├── scripts/           # register-aspaper-fork.py, check-btccore-patches.py, setup-upstreams.py
└── buildSrc/          # Gradle build conventions
```

## Licence

**GNU General Public License v3.0** — see [LICENSE](LICENSE). Inherited from Paper and
AdvancedSlimePaper; it is not a choice this fork could make differently.

| | |
|---|---|
| You may | Run it, modify it, redistribute it — **including commercially**. GPLv3 §4 explicitly allows charging for a copy. |
| You must | Ship the complete corresponding source under GPLv3, preserve the copyright notices, and **state that you modified it and when** (§5(a)). |
| You may not | Relicense under stricter terms, distribute closed source, or strip the attribution and present this work as your own — that terminates your rights under §8. |
| Marks | **"Born To Craft", "BTC Studio", "BTC-CORE", "BTCCore"** and the associated logos are **not** covered by the GPL. Fork the code freely, but rebrand your fork. |

Full attribution, the statement of modifications required by §5(a), and the trademark reservation
are in **[NOTICE.md](NOTICE.md)**. Read it before redistributing.

> The decompiled Minecraft sources produced during the build (`aspaper-server/src/minecraft/`) are
> Mojang's, governed by the [Minecraft EULA](https://www.minecraft.net/eula), and are never
> redistributed by this repository.