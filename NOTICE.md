# NOTICE — BTC-CORE

BTC-CORE is a fork of [AdvancedSlimePaper](https://github.com/InfernalSuite/AdvancedSlimePaper),
itself a fork of [Paper](https://github.com/PaperMC/Paper). It is distributed under the
**GNU General Public License v3.0** — see [LICENSE](LICENSE).

This file exists to satisfy GPLv3 §5(a) and §5(b): it states who modified this software, what was
modified, and which notices must be preserved when it is redistributed.

---

## 1. Copyright

| Scope | Holder |
|---|---|
| Modifications and original code introduced by this fork | **Copyright © 2026 Born To Craft Studio** |
| AdvancedSlimePaper base | Copyright © InfernalSuite and contributors |
| Paper base | Copyright © PaperMC and contributors |
| Patches ported from Purpur, Leaf, Gale, Lithium, Pufferfish, DivineMC, Petal, Kaiiju | Copyright © their respective authors — GPL-3.0 unless the entry below names another licence (MIT for some Leaf patches, LGPL-3.0-only for Lithium), credited in the header of each ported file and patch |
| Decompiled Minecraft sources (`aspaper-server/src/minecraft/`) | Copyright © Mojang AB — **not** covered by the GPL, governed by the [Minecraft EULA](https://www.minecraft.net/eula). Never redistributed by this repository. |

Original code introduced by Born To Craft Studio lives under:

- `api/src/main/java/dev/btc/core/`
- `aspaper-server/src/main/java/dev/btc/core/`
- `plugin/src/main/java/dev/btc/core/`
- `aspaper-server/minecraft-patches/features/000{3,4,5}-*.patch`
- `aspaper-server/paper-patches/features/0008-*.patch`
- `aspaper-server/minecraft-patches/features/0011-*.patch` (all but its `PlayerDataStorage` hunks,
  listed below) and `aspaper-server/minecraft-patches/features/0012-*.patch`

Derived from other forks, with their notices kept:

- `aspaper-server/src/main/java/dev/btc/core/async/ParallelTracker.java` and
  `aspaper-server/minecraft-patches/features/0009-*.patch` — DivineMC "Parallel entity tracker"
  (NONPLAYT, BX Team, GPL-3.0), itself derived from Petal's multithreaded tracker (peaches94,
  GPL-3.0).
- `aspaper-server/src/main/java/dev/btc/core/async/path/` (all but `PathfindingCallbacks.java`, a BTC
  addition), `aspaper-server/minecraft-patches/features/0010-*.patch` and its API hook
  `aspaper-server/paper-patches/features/0010-*.patch` — Petal "Async Pathfinding" (peaches94,
  GPL-3.0-only), fixed and updated by Kaiiju (GPL-3.0-only), as carried by Leaf (HaHaWTH,
  Taiyou06, Altiami, MrlingXD, hayanesuru; GPL-3.0).
- `aspaper-server/src/main/java/dev/btc/core/playerdata/PlayerFileWrite.java` and the
  `PlayerDataStorage` hunks of `aspaper-server/minecraft-patches/features/0011-*.patch` — Nitori
  "Async playerdata saving" (Gensokyo Reimagined, GPL-3.0-only), as carried by Leaf (Dreeam;
  GPL-3.0). Leaf's async `level.dat` save is not ported.
- `aspaper-server/src/main/java/dev/btc/core/parallel/` (`WorldTickCoordinator`, `WorldOwnership`,
  `MidTickBudget`, `WorldArrival`), `aspaper-server/src/main/java/dev/btc/core/world/WorldTickLoop.java`,
  `aspaper-server/minecraft-patches/features/0013-*.patch` and
  `aspaper-server/paper-patches/features/0011-*.patch` — DivineMC "Parallel world ticking"
  (NONPLAYT, BX Team, GPL-3.0), itself derived from SparklyPaper (SparklyPower). The mid-tick
  back-off figures are Moonrise's (Spottedleaf, GPL-3.0), already part of the Paper base.
  The per-world guards of those two patches (blocks, entities, chunks, waypoints, `CraftWorld`,
  `CraftBlock`, `CraftBlockState`) come from the same DivineMC patch, as do the redstone turbo of
  each world, the synchronised map index and the concurrent `progressChanged` of the advancements;
  the lock on entity activation and the watchdog dump of the world threads are Leaf's
  (hayanesuru, GPL-3.0). The lock on the scoreboard shared by every world is a BTC addition, as are the
  copies it hands out in place of its live views (`SharedView`).
  `HopperFlags` (hopper flags per world) and
  `ThreadOverride` (tree type, sculk source block, redstone `shouldSignal`, ignored block entity
  updates, one per thread) are ideas of SparklyPaper, rewritten for the reason given below.
  `WorldQuarantine` and
  `WorldTickSteps`, in the same package, the main-thread-only guard on closing a world and the
  refusal to wait for a chunk of another world are BTC additions.
  `WorldArrival` (no menu before a player's first tick in a world) and the hand-over of portals and
  ender pearls come from the same DivineMC patch: BTC-CORE puts the menu off where DivineMC drops
  it, and hands every journey between two worlds to the main thread (`CrossWorldQueue`, a BTC
  addition) where DivineMC uses the entity scheduler. The refusal to open the container of another
  world is an idea of SparklyPaper, rewritten. `ChunkStore` and `WorldLifecycleGate` are BTC
  additions, as is the hand-over to the main thread of a menu asked for a player of another world.
  The concurrent set of the pearls of a player and the gateway advancement of a pearl granted by
  the main thread are BTC additions: neither DivineMC nor SparklyPaper guards a flying pearl.
- `aspaper-server/src/main/java/dev/btc/core/event/world/` — `WorldTickStartEvent` and
  `WorldTickEndEvent` are an idea of SparklyPaper (SparklyPower), rewritten: SparklyPaper carries no
  licence file, so none of its text is copied.
- `aspaper-server/src/main/java/dev/btc/core/performance/TrackingRangeOverride.java` and
  `aspaper-server/minecraft-patches/features/0014-*.patch` — the per-entity tracking range is an idea
  of SparklyPaper ("Add per-entity tracking range overrides", MrPowerGamerBR, SparklyPower),
  rewritten for the same reason; the entity is not removed from the tracker and added again.
- `aspaper-server/src/main/java/dev/btc/core/performance/SensorScans.java` and
  `aspaper-server/minecraft-patches/features/0015-*.patch` — Leaf "Remove stream in PlayerSensor",
  "Remove stream in GolemSensor" (HaHaWTH) and "Remove stream in MobSensor", "Remove stream in
  TemptingSensor" (Taiyou06), MIT. The loops are gathered in one class and Mojang's streams stay
  in place when the option is off.
- `aspaper-server/src/main/java/dev/btc/core/performance/SimpleFarmChecks.java` and
  `aspaper-server/minecraft-patches/features/0016-*.patch` — the simple farm checks are an idea of
  SparklyPaper ("Blazingly Simple Farm Checks", MrPowerGamerBR, SparklyPower), rewritten for the
  same reason: the hook sits in `getGrowthSpeed`, rain still counts, Paper's tick rates still
  apply, and the middle ages of a crop are not skipped.
- `aspaper-server/minecraft-patches/features/0017-*.patch` and, under
  `aspaper-server/src/main/java/dev/btc/core/performance/`, `VarIntWrites.java`,
  `EntityPacketRules.java` and `EntityMotionTypes.java` — the network lot, each element as carried
  by Leaf: Paper pull request 10172 "Optimise non-flush packet sending" (Spottedleaf, Quang Tran;
  GPL-3.0-only); Velocity "Optimize varint writing" (Andrew Steinborn, GPL-3.0-only) through Gale
  (Martijn Muijsers, GPL-3.0-only); Purpur "Dont send useless entity packets" (William Blake
  Galbreath, MIT); Canvas "Filter ClientboundSetEntityMotionPacket" (Dueris, GPL-3.0-only),
  narrowed and given a configurable list. The skipped distance of an unchanged velocity is an idea
  of SparklyPaper (MrPowerGamerBR), rewritten.
- `aspaper-server/minecraft-patches/features/0018-*.patch` and, under
  `aspaper-server/src/main/java/dev/btc/core/performance/`, `RaytraceCulling.java`,
  `OcclusionScan.java`, `OpacityIndex.java` and `ViewerCulling.java` — the raytrace culling. The
  per-player tracking, the index of opaque blocks and the hooks are BTC additions; the rays are
  those of the library named in §5. Nothing is taken from the EntityCulling mod (tr7zw Protective
  License) nor from DivineMC's port of it ("Raytrace Entity Culling", NONPLAYT), which only showed
  where the tracker has to ask.
- `aspaper-server/src/main/java/dev/btc/core/performance/LatencySpread.java` and
  `aspaper-server/minecraft-patches/features/0019-*.patch` — Gale "Spread out sending all player
  info" (Martijn Muijsers, GPL-3.0-only), based on Purpur "Spread out and optimise player list
  ticks" (James Lyne, MIT), as carried by Leaf. Gale's buckets of players are replaced by the place
  of a player in the list.
- `aspaper-server/src/main/java/dev/btc/core/performance/PistonShapes.java`,
  `PistonShapeSlots.java` and `aspaper-server/minecraft-patches/features/0020-*.patch` — Lithium
  "moving_block_shapes" (`PistonMovingBlockEntityMixin`, 2No2Name, LGPL-3.0-only), as ported by Leaf
  "Lithium: Cache retracting piston collision shapes" (HaHaWTH), with its test on the facing. The
  shapes are held by a class of the fork created on first use, and the vanilla code stays in place
  when the option is off.
- `aspaper-server/minecraft-patches/features/0038-*.patch` and `0040-*.patch` — Leaf 0176 "Paper PR:
  Fix cancelled Projectile Events still consuming arrows" (Tamion, PaperMC/Paper#12124,
  GPL-3.0-only), Leaf `ver/26.3` `dde98e918ab9338fde5c14467c7e0522e4bd9dae`; the bolt of an accepted
  crossbow shot always leaves the crossbow (BTC addition, 0040).
- `aspaper-server/minecraft-patches/features/0041-*.patch` — Leaf 0278 "fix skeleton horse trap NPE"
  (hayanesuru, GPL-3.0), same Leaf revision.
- `aspaper-server/src/main/java/dev/btc/core/parallel/ThreadLocalRandomSource.java`,
  `minecraft-patches/features/0039-*.patch`, `paper-patches/features/0016-*.patch` — the idea of
  Luminol 0004 / paper 0003 "Correct thread unsafe random sources" (MrHua269, GPL-3.0),
  Luminol-Custom-Archived `dev/26.2` `38a6a1af58b478f7507d8c5b8a2884eee9859fcb`; the Folia class it
  uses is replaced by a thread-local source of ours.
- `aspaper-server/src/main/java/dev/btc/core/performance/JoinChunkTicket.java` and
  `minecraft-patches/features/0042-*.patch` — Leaf 0191 "Paper PR: Add ticket on player join to avoid
  chunk load-unload-load cycle" (Jason Penilla, PaperMC/Paper#11398, GPL-3.0-only), same Leaf revision;
  opt-in.
- `aspaper-server/src/main/java/dev/btc/core/performance/ChunkLoadGuards.java` and
  `minecraft-patches/features/0043-*.patch` to `0045-*.patch` — Leaf 0144 "Prevent zombie
  reinforcements loading chunks" (Newwind, PaperMC/Paper#11175, GPL-3.0-only), Leaf 0062 "Don't load
  chunks to spawn phantoms" (Gale, from MultiPaper by PureGero, GPL-3.0-only) and Leaf 0009 "Reduce
  projectile chunk loading" (Gale, from Airplane by Technove, GPL-3.0-only), same Leaf revision;
  opt-in, with per-world and per-projectile counters in place of Airplane's statics.
- `aspaper-server/src/main/java/dev/btc/core/security/item/` (`ItemComponentLimits`, `UnsafeEquipment`,
  `ItemSanitationLog`), the oversized-stack, instant-effect, command-nesting, duplicate-UUID, debug-stick
  and minecart/vehicle-collision patches — fixes taken from ScissorsMC/Scissors-ASP (GPL-3.0; base Paper
  26.3 build 273), credited by commit in the history of this repository: `a5bea5fdcc`, `efac43ca5e`,
  `b00fecccd2`, `3090705722`, `bef020abcd`, `8394233615`, `b3d0a42ada`, `ed6f5763df`, `70ecf94ad4`,
  and Scissors patches 0001 and 0002. The limits on item components are ours (higher than Scissors', so a shulker
  box holding items with a long lore is kept), as are the quarantine, the creative-slot guard and every
  option key.
- The autosave spread and the closing of a container at a teleport — CraftCanvasMC/Canvas `1a05366b`,
  `91e21cec`, `2949565d` (Dueris, GPL-3.0), without the Folia region-thread parts. The container closed
  when its player mounts a vehicle — Xymb's MultiPaper patch 0274 "Fix Ikea dupe" `dc21c97c` (GPL-3.0),
  extended to mounting.
- Fixes Paper had not merged: #13707 / #13782 (a denied block with an allowed item use, Szybks `7c590058`),
  #14546 (advancements saved before a reload), #14605 (the join teleport anchor, xxApfelsaft), #14571 and
  #14464 (leaks of the Bukkit and the entity schedulers), #14565 (`RedstoneWireTurbo`), #14581 (races of
  the command tree). ASP fixes taken from the forks of Szybks and from ASP `develop`: #177 (persistent
  data container of a Slime world), #164 (stable world UUID, opt-in), #208, #211, #212.

## 2. Statement of modifications

Required by GPLv3 §5(a). A summary; the authoritative record is the git history of this repository.

| Area | Modification |
|---|---|
| NMS hooks | 333 hunks over 142 files (`scripts/check-btccore-patches.py`) shipped as Paperweight feature patches: hopper / collision / light / redstone throttles, redstone compiler, projectile limits and pooling, batched inventory updates, chunk prefetch, per-world tick rate, vanilla tick suppression, batched recipe finalisation. |
| Zero Features | Vanilla recipes, advancements and stats loading suppressed; per-world switches for light engine, void generator, collisions, cramming, block updates and sleep tick. |
| BTC APIs | Visual API (packet display entities, virtual inventories), island catch-up API, BlockValueCache, `PreDamageCalculationEvent`, `EntityTargetPlayerEvent`, `PlayerCellChangeEvent` (a move into another block), `WorldTickStartEvent` / `WorldTickEndEvent`, build-identity contract check, entity census (counts per world, category and type, caps per world and category; opt-in). |
| Slime save | Opt-in: the encoded block states and biomes of a stored section are kept between saves (`SlimeChunkSectionSkeleton` is a class in place of a record, same constructor and accessors); the leased worlds may be saved side by side at shutdown (`SaveWindow`). BTC code; the idea of not encoding an unmodified chunk again is Pumpkin's dirty flag, nothing is ported. |
| Shared chunk packets | Opt-in: players sent the same chunk in the same pass of a world's player chunk loader share one packet object (`SharedChunkPackets`). BTC code; the idea is the chunk packet cache SteelMC empties each tick and Minestom's `CachedPacket`, nothing is ported. |
| Runtime plugin | `ASPaperPlugin` renamed `BTCCore`; the separate `BTCBridge` plugin folded into it; ships as `btccore-plugin`. |
| Game rules | Rules applied with the owning `ServerLevel` so change callbacks fire. |
| World freeze at rest | Opt-in: a world with no player, no ticket and no chunk loaded stops ticking until one comes in (`WorldRest`). BTC code, nothing is ported. |
| World quarantine | Opt-in: a Slime world whose tick throws is unloaded (crash report, players moved out, one save) instead of stopping the server. |
| World diagnostics | Opt-in: the tick cost of each world over a window (`/btccore worlds`), and the unloaded worlds still in memory (`/btccore leaks`). |
| Security | Sentinel anticheat, CPS limiting, combat log, reach validation, exploit logging. |
| Ports | Suffocation optimisation and inactive-goal throttle (Pufferfish), async mob spawning (Leaf), parallel entity tracker narrowed to a read-only scan (DivineMC), async pathfinding with the path applied on the tick thread (Petal, Kaiiju, via Leaf), async player data save with per-player ordering and a forced-to-disk temporary file (Nitori, via Leaf), parallel world ticking — scheduling, thread ownership, per-world guards, the statics shared between worlds, the scoreboard lock, journeys between worlds handed to the main thread and the Slime world storage, with a barrier that reports every failing world (DivineMC, from SparklyPaper), controllable minecarts and gameplay toggles (Purpur), the latencies of the player list spread over the ticks (Gale, via Leaf), the collision shapes of a retracting piston built once (Lithium, via Leaf). |

Removed from the upstream base: a silk-touch-spawner patch that targeted datagen
(`VanillaBlockLoot.java`) and therefore never executed at server boot.

## 3. What the GPL does and does not allow

Stated plainly, because it is often misread in both directions.

**You may**, under GPLv3:

- run BTC-CORE for any purpose, including commercially;
- study and modify it;
- redistribute it, modified or not, **including for a fee**;
- run a paid Minecraft server with it.

**You must**, when you redistribute it, modified or not:

- license the whole work under GPLv3 and provide the **complete corresponding source**;
- preserve every copyright notice, this NOTICE file, and the LICENSE file;
- **state prominently that you modified it, and on what date** (§5(a));
- keep the attribution to Born To Craft Studio, InfernalSuite and PaperMC intact.

**You may not**:

- relicense this work, or any derivative, under terms more restrictive than GPLv3 — including a
  "no resale" clause. GPLv3 does not permit it, and neither do we;
- distribute it as closed source;
- strip or rewrite the attribution above and present this work as your own. That is not merely
  impolite — it is a licence violation, and it terminates your rights under §8;
- use the Born To Craft Studio names or marks on a redistribution (see §4).

## 4. Names and marks — reserved

**"Born To Craft", "Born To Craft Studio", "BTC Studio", "BTC-CORE", "BTCCore", "BTCVelocity",
"BTCSky"**, the associated logos, and the `borntocraftstudio.net` domain are marks of Born To Craft
Studio. **They are not licensed under the GPL** — copyright licences do not grant trademark rights,
and this one grants none.

Concretely: you are free to fork this code and even to sell your fork, but you must **rebrand it**.
You may state factually that your work is derived from BTC-CORE. You may not name it BTC-CORE,
publish it under our marks, or present it in a way that suggests it comes from or is endorsed by
Born To Craft Studio.

## 5. Third-party components

Dependencies retain their own licences (Adventure, Netty, HikariCP, Lettuce, Cloud, Log4j, and the
others declared in `gradle/libs.versions.toml` / the module build files). Nothing in this NOTICE
alters them.

Copied into this repository, with its notice at the head of each file:

- `aspaper-server/src/main/java/com/logisticscraft/occlusionculling/` —
  [OcclusionCulling](https://github.com/LogisticsCraft/OcclusionCulling), **MIT**,
  Copyright (c) 2021 LogisticsCraft. Copied from its `master` branch with the licence header added
  to each file. One file is modified: in `OcclusionCullingInstance.java`, `isAABBVisible` throws
  what it caught instead of printing the stack and answering "visible" (the caller reports it once
  and shows the entity). The MIT notice must stay in every copy.

## 6. Reporting a licence violation

Open an issue at <https://github.com/RenaudRl/BTC-CORE-Fork/issues> or contact Born To Craft Studio
through <https://borntocraftstudio.net>.
