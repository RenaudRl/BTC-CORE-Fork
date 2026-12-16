package dev.btc.core.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.ChunkEntitySlices;
import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.EntityLookup;
import ca.spottedleaf.moonrise.patches.collisions.CollisionUtil;
import dev.btc.core.config.BTCCoreConfig;
import io.papermc.paper.configuration.WorldConfiguration;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.entity.vehicle.boat.ChestBoat;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartChest;
import net.minecraft.world.entity.vehicle.minecart.MinecartCommandBlock;
import net.minecraft.world.entity.vehicle.minecart.MinecartFurnace;
import net.minecraft.world.entity.vehicle.minecart.MinecartHopper;
import net.minecraft.world.entity.vehicle.minecart.MinecartSpawner;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.entity.vehicle.minecart.NewMinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.spigotmc.SpigotWorldConfig;

/**
 * Scissors-ASP b3d0a42ada and ed6f5763df (7.6): with {@code performance.vehicle-collisions.bound-work} on, a minecart or a boat
 * looks at 16 candidates and 256 scan steps at most per phase and per tick, so a pile of 376 minecarts stops costing O(n^2).
 */
@AllFeatures
class VehicleCollisionLimitTest {
    private boolean bounded;
    private int candidates;
    private int scanSteps;

    @BeforeEach
    void theBoundsOfTheReport() {
        this.bounded = BTCCoreConfig.vehicleCollisionBound;
        this.candidates = BTCCoreConfig.vehicleCollisionMaxCandidates;
        this.scanSteps = BTCCoreConfig.vehicleCollisionMaxScanSteps;
        BTCCoreConfig.vehicleCollisionBound = true;
        BTCCoreConfig.vehicleCollisionMaxCandidates = 16;
        BTCCoreConfig.vehicleCollisionMaxScanSteps = 256;
    }

    @AfterEach
    void theConfiguredBoundsBack() {
        BTCCoreConfig.vehicleCollisionBound = this.bounded;
        BTCCoreConfig.vehicleCollisionMaxCandidates = this.candidates;
        BTCCoreConfig.vehicleCollisionMaxScanSteps = this.scanSteps;
    }

    @Test
    void limitsRepeatWarningsToEveryFiveMinutes() throws ReflectiveOperationException {
        final var interval = VehicleEntity.class.getDeclaredField("COLLISION_OVERFLOW_WARNING_INTERVAL");
        interval.setAccessible(true);
        assertEquals(300_000L, interval.getLong(null));
    }

    @Test
    void honorsSmallerConfiguredLimit() {
        assertEquals(8, collisionLimit(8));
        assertEquals(1, collisionLimit(1));
        assertEquals(16, collisionLimit(16));
        assertEquals(16, collisionLimit(17));
    }

    @Test
    void handlesDisabledAndExcessiveConfiguration() {
        assertEquals(0, collisionLimit(0));
        assertEquals(0, collisionLimit(-1));
        assertEquals(16, collisionLimit(1000));
    }

    @Test
    void theKeyedMaximumReplacesTheBuiltInSixteen() {
        BTCCoreConfig.vehicleCollisionMaxCandidates = 4;
        assertEquals(4, collisionLimit(1000));
        assertEquals(2, collisionLimit(2));
    }

    @Test
    void evaluatesPredicatesOnlyForBoundedRawCandidates() {
        final AtomicInteger evaluations = new AtomicInteger();
        final List<Entity> candidates = Collections.nCopies(100, null);
        final List<Entity> selected = filterCollisionCandidates(candidates, entity -> {
            evaluations.incrementAndGet();
            return true;
        }, 16);

        assertEquals(16, evaluations.get());
        assertEquals(16, selected.size());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 8, 16, 1000})
    void boundsMovementForTheReported376MinecartPile(final int configuredLimit) throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(configuredLimit);
        final List<CountingMinecart> carts = fixture.pile(376);
        final int limit = Math.min(configuredLimit, 16);
        int collisionChecks = 0;
        for (final CountingMinecart cart : carts) {
            final List<Entity> unlimited = new ArrayList<>();
            fixture.chunk(0, 0).getEntities(cart, cart.getBoundingBox(), unlimited, null);
            assertEquals(375, unlimited.size());
            final List<AABB> shapes = new ArrayList<>();
            assertTrue(CollisionUtil.getEntityHardCollisions(fixture.level, cart, cart.getBoundingBox(), shapes, 0, null));
            assertEquals(limit, shapes.size());
            collisionChecks += cart.collisionChecks;
            assertFalse(cart.isRemoved());
        }
        assertEquals(376 * limit, collisionChecks);
    }

    @Test
    void withTheKeyOffTheOriginalUnboundedQueryIsUsed() throws ReflectiveOperationException {
        BTCCoreConfig.vehicleCollisionBound = false;
        final Fixture fixture = new Fixture(8);
        final List<CountingMinecart> pile = fixture.pile(40);
        final CountingMinecart cart = pile.getFirst();
        final List<Entity> everyone = new ArrayList<>(pile.subList(1, pile.size()));
        when(fixture.level.getEntities(eq(cart), any(AABB.class))).thenReturn(everyone);
        assertEquals(39, cart.getHardCollisionEntities(cart.getBoundingBox(), null).size());
        verify(fixture.lookup, never()).getChunk(anyInt(), anyInt());
    }

    @Test
    void sharesMovementBudgetAcrossBothSinksAndResetsNextTick() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(8);
        final CountingMinecart cart = fixture.pile(40).getFirst();
        doCallRealMethod().when(fixture.level).getEntityCollisions(any(), any());
        assertEquals(8, fixture.level.getEntityCollisions(cart, cart.getBoundingBox()).size());
        final List<AABB> shapes = new ArrayList<>();
        assertFalse(CollisionUtil.getEntityHardCollisions(fixture.level, cart, cart.getBoundingBox(), shapes, 0, null));
        assertEquals(8, cart.collisionChecks);
        fixture.tick++;
        assertTrue(CollisionUtil.getEntityHardCollisions(fixture.level, cart, cart.getBoundingBox(), shapes, 0, null));
        assertEquals(16, cart.collisionChecks);
        assertEquals(8, shapes.size());
    }

    @Test
    void chargesRejectedPredicatesAndReentrantQueries() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(8);
        final CountingMinecart cart = fixture.pile(40).getFirst();
        final AtomicInteger predicates = new AtomicInteger();
        assertTrue(cart.getHardCollisionEntities(cart.getBoundingBox(), entity -> {
            predicates.incrementAndGet();
            assertTrue(cart.getHardCollisionEntities(cart.getBoundingBox(), null).isEmpty());
            return false;
        }).isEmpty());
        assertEquals(8, predicates.get());
        assertTrue(cart.getHardCollisionEntities(cart.getBoundingBox(), null).isEmpty());
        // Movement must not starve the independent push/pickup phase.
        assertEquals(8, cart.pushCandidates(entity -> true).size());
        assertTrue(cart.pushCandidates(entity -> true).isEmpty());
    }

    @Test
    void preservesSmallQueriesAndCheckOnlySemantics() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(8);
        final CountingMinecart cart = fixture.pile(3).getFirst();
        assertEquals(2, cart.getHardCollisionEntities(cart.getBoundingBox(), null).size());
        assertTrue(CollisionUtil.getEntityHardCollisions(
            fixture.level, cart, cart.getBoundingBox(), null, CollisionUtil.COLLISION_FLAG_CHECK_ONLY, null
        ));
        assertEquals(1, cart.collisionChecks);
        assertEquals(2, cart.pushCandidates(entity -> true).size());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void disabledCollisionsDoNotScanOrEvaluatePredicates(final int configuredLimit) throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(configuredLimit);
        final CountingMinecart cart = fixture.pile(3).getFirst();
        final Predicate<Entity> fail = entity -> { throw new AssertionError("Disabled collision predicate"); };
        assertTrue(cart.getHardCollisionEntities(cart.getBoundingBox(), fail).isEmpty());
        assertTrue(cart.pushCandidates(fail).isEmpty());
        verify(fixture.lookup, never()).getChunk(anyInt(), anyInt());
    }

    @Test
    void boundsNonintersectingCandidatesBeforeReadingTheirBoxes() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(16);
        final CountingMinecart cart = fixture.cart(8, 8, 8);
        final AtomicInteger boxReads = new AtomicInteger();
        for (int i = 0; i < 376; ++i) {
            final Entity entity = mock(Entity.class);
            when(entity.getId()).thenReturn(10_000 + i);
            when(entity.getBoundingBox()).thenAnswer(invocation -> {
                boxReads.incrementAndGet();
                return new AABB(12, 8, 12, 13, 9, 13);
            });
            fixture.chunk(0, 0).addEntity(entity, 0);
        }
        assertTrue(cart.getHardCollisionEntities(cart.getBoundingBox(), null).isEmpty());
        // One chunk visit, one section visit, and the source cart also use scan steps.
        assertEquals(253, boxReads.get());
        assertTrue(cart.getHardCollisionEntities(cart.getBoundingBox(), null).isEmpty());
        assertEquals(253, boxReads.get());
    }

    @Test
    void sharesScanBudgetAcrossChunksAndSections() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(16);
        final CountingMinecart cart = fixture.cart(8, 8, 8);
        for (int x = -1; x <= 1; ++x) {
            fixture.cart(x * 16 + 8, 8, 8);
        }
        // None of the stored carts intersect this box, but the search visits their sections.
        final AABB box = new AABB(-16, 0, 0, 31, 256, 1);
        final VehicleEntity.CollisionBudget budget = new VehicleEntity.CollisionBudget();
        budget.reset(0, 16);
        final List<Entity> candidates = new ArrayList<>();
        int queries = 0;
        while (!fixture.lookup.getVehicleCollisionEntities(cart, box, candidates, 17, false, budget)) {
            assertTrue(++queries < 10);
        }
        assertTrue(candidates.isEmpty());
        assertFalse(budget.tryScan());
        budget.reset(0, 16);
        assertFalse(budget.tryScan());
        budget.reset(1, 16);
        assertTrue(budget.tryScan());
    }

    @Test
    void boundsEmptyChunkTraversalForLargeMovementBoxes() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(16);
        final CountingMinecart cart = fixture.cart(8, 8, 8);
        assertTrue(cart.getHardCollisionEntities(new AABB(-100_000, 0, -100_000, 100_000, 10, 100_000), null).isEmpty());
        verify(fixture.lookup, times(256)).getChunk(anyInt(), anyInt());
    }

    @Test
    void boundsBothMinecartBehaviorsAcrossRepeatedSteps() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(8);
        final CountingMinecart cart = fixture.pile(40).getFirst();
        new OldMinecartBehavior(cart).pushAndPickupEntities();
        assertTrue(cart.pushCandidates(entity -> true).isEmpty());
        fixture.tick++;
        final NewMinecartBehavior behavior = new NewMinecartBehavior(cart);
        assertFalse(behavior.pickupEntities(cart.getBoundingBox()));
        assertFalse(behavior.pushEntities(cart.getBoundingBox()));
        assertTrue(cart.pushCandidates(entity -> true).isEmpty());
    }

    @Test
    void boundsBoatMovementToo() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(8);
        fixture.pile(40);
        final Boat boat = new Boat(EntityTypes.OAK_BOAT, fixture.level, () -> Items.OAK_BOAT);
        boat.setPos(8, 8, 8);
        final List<AABB> shapes = new ArrayList<>();
        assertTrue(CollisionUtil.getEntityHardCollisions(fixture.level, boat, boat.getBoundingBox(), shapes, 0, null));
        assertEquals(8, shapes.size());
        assertTrue(boat.getHardCollisionEntities(boat.getBoundingBox(), null).isEmpty());
    }

    @ParameterizedTest
    @MethodSource("vehicleFactories")
    void boundsAllVehicleVariants(final Function<Level, VehicleEntity> factory) throws ReflectiveOperationException {
        final Fixture fixture = new Fixture(8);
        fixture.pile(40);
        final VehicleEntity vehicle = factory.apply(fixture.level);
        vehicle.setPos(8, 8, 8);
        final List<AABB> shapes = new ArrayList<>();
        assertTrue(CollisionUtil.getEntityHardCollisions(fixture.level, vehicle, vehicle.getBoundingBox(), shapes, 0, null));
        assertEquals(8, shapes.size());
        assertTrue(vehicle.getHardCollisionEntities(vehicle.getBoundingBox(), null).isEmpty());
        assertFalse(vehicle.isRemoved());
    }

    private static Stream<Function<Level, VehicleEntity>> vehicleFactories() {
        return Stream.of(
            level -> new MinecartChest(EntityTypes.CHEST_MINECART, level),
            level -> new MinecartCommandBlock(EntityTypes.COMMAND_BLOCK_MINECART, level),
            level -> new MinecartFurnace(EntityTypes.FURNACE_MINECART, level),
            level -> new MinecartHopper(EntityTypes.HOPPER_MINECART, level),
            level -> new MinecartSpawner(EntityTypes.SPAWNER_MINECART, level),
            level -> new MinecartTNT(EntityTypes.TNT_MINECART, level),
            level -> new ChestBoat(EntityTypes.OAK_CHEST_BOAT, level, () -> Items.OAK_CHEST_BOAT)
        );
    }

    private static final class Fixture {
        final ServerLevel level = mock(ServerLevel.class);
        final EntityLookup lookup = mock(EntityLookup.class);
        final Map<Long, ChunkEntitySlices> chunks = new HashMap<>();
        long tick;

        Fixture(final int configuredLimit) throws ReflectiveOperationException {
            final WorldConfiguration config = mock(WorldConfiguration.class);
            config.collisions = config.new Collisions();
            config.collisions.maxEntityCollisions = configuredLimit;
            config.entities = mock(WorldConfiguration.Entities.class);
            config.entities.spawning = mock(WorldConfiguration.Entities.Spawning.class);
            config.entities.spawning.despawnTime = new it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap<>();
            config.scoreboards = mock(WorldConfiguration.Scoreboards.class);
            when(this.level.paperConfig()).thenReturn(config);
            final var spigotConfig = Level.class.getDeclaredField("spigotConfig");
            spigotConfig.setAccessible(true);
            spigotConfig.set(this.level, mock(SpigotWorldConfig.class));
            when(this.level.enabledFeatures()).thenReturn(FeatureFlags.VANILLA_SET);
            when(this.level.dimension()).thenReturn(Level.OVERWORLD);
            when(this.level.getGameTime()).thenAnswer(invocation -> this.tick);
            final AtomicInteger ids = new AtomicInteger();
            when(this.level.getNextEntityId()).thenAnswer(invocation -> ids.incrementAndGet());
            when(this.level.moonrise$getEntityLookup()).thenReturn(this.lookup);
            when(this.lookup.getChunk(anyInt(), anyInt())).thenAnswer(invocation ->
                this.chunks.get(ChunkPos.pack(invocation.getArgument(0), invocation.getArgument(1)))
            );
            doCallRealMethod().when(this.lookup).getVehicleCollisionEntities(any(), any(), anyList(), anyInt(), anyBoolean(), any());
        }

        ChunkEntitySlices chunk(final int x, final int z) {
            return this.chunks.computeIfAbsent(ChunkPos.pack(x, z), key ->
                new ChunkEntitySlices(this.level, x, z, FullChunkStatus.ENTITY_TICKING, null, -4, 19)
            );
        }

        CountingMinecart cart(final int x, final int y, final int z) {
            final CountingMinecart cart = new CountingMinecart(this.level);
            cart.setPos(x, y, z);
            this.chunk(x >> 4, z >> 4).addEntity(cart, y >> 4);
            return cart;
        }

        List<CountingMinecart> pile(final int count) {
            final List<CountingMinecart> carts = new ArrayList<>();
            for (int i = 0; i < count; ++i) {
                carts.add(this.cart(8, 8, 8));
            }
            return carts;
        }
    }

    private static final class CountingMinecart extends Minecart {
        int collisionChecks;

        CountingMinecart(final Level level) {
            super(EntityTypes.MINECART, level);
        }

        @Override
        public boolean canCollideWith(final Entity entity) {
            ++this.collisionChecks;
            return super.canCollideWith(entity);
        }

        List<Entity> pushCandidates(final Predicate<? super Entity> predicate) {
            return this.getCollisionEntities(this.getBoundingBox(), predicate);
        }
    }

    private static int collisionLimit(final int configuredLimit) {
        try {
            final Method method = VehicleEntity.class.getDeclaredMethod("collisionLimit", int.class);
            method.setAccessible(true);
            return (int)method.invoke(null, configuredLimit);
        } catch (final NoSuchMethodException | IllegalAccessException | InvocationTargetException exception) {
            throw new AssertionError(exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Entity> filterCollisionCandidates(
        final List<Entity> candidates, final Predicate<? super Entity> predicate, final int collisionLimit
    ) {
        try {
            final Method method = VehicleEntity.class.getDeclaredMethod("filterCollisionCandidates", List.class, Predicate.class, int.class);
            method.setAccessible(true);
            return (List<Entity>)method.invoke(null, candidates, predicate, collisionLimit);
        } catch (final NoSuchMethodException | IllegalAccessException | InvocationTargetException exception) {
            throw new AssertionError(exception);
        }
    }
}
