package dev.btc.core.performance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.ChunkEntitySlices;
import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.EntityLookup;
import dev.btc.core.config.BTCCoreConfig;
import io.papermc.paper.configuration.WorldConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartChest;
import net.minecraft.world.entity.vehicle.minecart.MinecartFurnace;
import net.minecraft.world.entity.vehicle.minecart.MinecartHopper;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.LevelCallback;
import org.bukkit.support.environment.AllFeatures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.spigotmc.SpigotWorldConfig;

/**
 * Scissors-ASP b3d0a42ada (7.6): a new minecart is refused in a chunk that already holds {@code max} of them
 * ({@code performance.minecarts.limit-per-chunk}). Nothing that exists is removed. Real entities and the real chunk
 * index, a mocked level: no server is started.
 */
@AllFeatures
class MinecartPopulationLimitTest {
    private boolean limited;
    private int max;

    @BeforeEach
    void theLimitOfTheReport() {
        this.limited = BTCCoreConfig.minecartLimitPerChunk;
        this.max = BTCCoreConfig.minecartMaxPerChunk;
        BTCCoreConfig.minecartLimitPerChunk = true;
        BTCCoreConfig.minecartMaxPerChunk = 100;
    }

    @AfterEach
    void theConfiguredLimitBack() {
        BTCCoreConfig.minecartLimitPerChunk = this.limited;
        BTCCoreConfig.minecartMaxPerChunk = this.max;
    }

    @Test
    void refusesSpawnsAfterOneHundredWithoutRemovingAnyCarts() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        for (int i = 0; i < 3100; ++i) {
            final Minecart cart = fixture.cart(0, i % 2 == 0 ? -32 : 300, 0);
            assertEquals(i < 100, fixture.lookup.addNewEntity(cart), "spawn " + i);
            assertFalse(cart.isRemoved());
            assertEquals(Math.min(i + 1, 100), fixture.count(0, 0));
            if (i >= 100) {
                assertNull(fixture.lookup.get(cart.getId()));
                assertNull(fixture.lookup.get(cart.getUUID()));
            }
        }
        assertEquals(100, fixture.tracked.size());
        assertEquals(100, fixture.lookup.getEntityCount());
        assertTrue(fixture.tracked.stream().noneMatch(Entity::isRemoved));
    }

    @Test
    void withTheKeyOffNothingIsRefused() throws ReflectiveOperationException {
        BTCCoreConfig.minecartLimitPerChunk = false;
        final Fixture fixture = new Fixture();
        for (int i = 0; i < 300; ++i) {
            assertTrue(fixture.lookup.addNewEntity(fixture.cart(0, 8, 0)), "spawn " + i);
        }
        assertEquals(300, fixture.count(0, 0));
    }

    @Test
    void theConfiguredMaximumIsTheLimit() throws ReflectiveOperationException {
        BTCCoreConfig.minecartMaxPerChunk = 7;
        final Fixture fixture = new Fixture();
        fixture.fill(0, 0, 7);
        assertFalse(fixture.lookup.addNewEntity(fixture.cart(8, 8, 8)));
        assertEquals(7, fixture.count(0, 0));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void leavesExistingSavedPilesAlone(final boolean legacy) throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        final List<Entity> saved = new ArrayList<>();
        for (int i = 0; i < 3100; ++i) {
            saved.add(fixture.cart(0, 8, 0));
        }
        if (legacy) {
            fixture.lookup.addLegacyChunkEntities(saved, new ChunkPos(0, 0));
        } else {
            fixture.lookup.addEntityChunkEntities(saved, new ChunkPos(0, 0));
        }
        assertEquals(3100, fixture.count(0, 0));
        assertEquals(3100, fixture.tracked.size());
        assertTrue(saved.stream().noneMatch(Entity::isRemoved));
        assertFalse(fixture.lookup.addNewEntity(fixture.cart(0, 8, 0)));
        assertEquals(3100, fixture.count(0, 0));
    }

    @Test
    void combinesAllMinecartTypesButLeavesOtherEntitiesAlone() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        fixture.fill(0, 0, 96);
        final List<AbstractMinecart> variants = List.of(
            new MinecartChest(EntityTypes.CHEST_MINECART, fixture.level),
            new MinecartHopper(EntityTypes.HOPPER_MINECART, fixture.level),
            new MinecartFurnace(EntityTypes.FURNACE_MINECART, fixture.level),
            new MinecartTNT(EntityTypes.TNT_MINECART, fixture.level)
        );
        for (final AbstractMinecart cart : variants) {
            assertTrue(fixture.lookup.addNewEntity(cart));
        }
        assertEquals(100, fixture.count(0, 0));
        assertFalse(fixture.lookup.addNewEntity(new MinecartChest(EntityTypes.CHEST_MINECART, fixture.level)));
        assertTrue(fixture.lookup.addNewEntity(new Boat(EntityTypes.OAK_BOAT, fixture.level, () -> Items.OAK_BOAT)));
        assertEquals(101, fixture.lookup.getEntityCount());
    }

    @Test
    void keepsAdjacentChunksIndependentIncludingNegativeCoordinates() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        fixture.fill(-1, 0, 100);
        fixture.fill(0, 0, 100);
        fixture.fill(1, 0, 100);
        assertFalse(fixture.lookup.addNewEntity(fixture.cart(-1, 8, 0)));
        assertEquals(100, fixture.count(-1, 0));
        assertEquals(100, fixture.count(0, 0));
        assertEquals(100, fixture.count(1, 0));
    }

    @Test
    void countsMovingCartsWithoutBlockingOrRemovingThem() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        fixture.fill(0, 0, 100);
        final Minecart incoming = fixture.cart(24, 8, 0);
        assertTrue(fixture.lookup.addNewEntity(incoming));
        incoming.setPos(8, 8, 0);
        assertFalse(incoming.isRemoved());
        assertEquals(8, incoming.getX());
        assertEquals(101, fixture.count(0, 0));
        assertEquals(0, fixture.count(1, 0));
        assertFalse(fixture.lookup.addNewEntity(fixture.cart(8, 8, 0)));
        incoming.setPos(24, 8, 0);
        assertEquals(100, fixture.count(0, 0));
        assertEquals(1, fixture.count(1, 0));
    }

    @Test
    void releasesSpawnSlotOnRemovalButNotOnVerticalMovement() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        final List<Minecart> carts = fixture.fill(0, 0, 100);
        for (int y = -48; y < 300; y += 16) {
            carts.getFirst().setPos(8, y, 0);
            assertEquals(100, fixture.count(0, 0));
        }
        carts.getFirst().setRemoved(Entity.RemovalReason.DISCARDED, null);
        assertEquals(99, fixture.count(0, 0));
        final Minecart replacement = fixture.cart(0, 8, 0);
        assertTrue(fixture.lookup.addNewEntity(replacement));
        assertSame(replacement, fixture.lookup.get(replacement.getId()));
        assertEquals(100, fixture.count(0, 0));
    }

    @Test
    void preservesCargoWhenRefusingContainerCartSpawn() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        fixture.fill(0, 0, 100);
        final MinecartChest cart = new MinecartChest(EntityTypes.CHEST_MINECART, fixture.level);
        cart.setItem(0, new ItemStack(Items.DIAMOND, 64));
        assertFalse(fixture.lookup.addNewEntity(cart));
        assertFalse(cart.isRemoved());
        assertEquals(64, cart.getItem(0).getCount());
        assertNull(fixture.lookup.get(cart.getUUID()));
        verify(fixture.level, never()).addFreshEntity(any(Entity.class));
        assertEquals(100, fixture.lookup.getEntityCount());
    }

    @Test
    void doesNotRefuseDimensionTransfers() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        fixture.fill(0, 0, 100);
        final Minecart transferred = fixture.cart(8, 8, 0);
        // ServerLevel passes false when there is no spawn reason, as with dimension transfers.
        assertTrue(fixture.lookup.addNewEntity(transferred, false));
        assertFalse(transferred.isRemoved());
        assertEquals(101, fixture.count(0, 0));
        assertFalse(fixture.lookup.addNewEntity(fixture.cart(8, 8, 0)));
    }

    @Test
    void releasesCountOnUnloadAndLimitsNewWorldgenCarts() throws ReflectiveOperationException {
        final Fixture fixture = new Fixture();
        for (final Minecart resident : fixture.fill(0, 0, 100)) {
            resident.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK, null);
        }
        assertEquals(0, fixture.count(0, 0));
        assertEquals(0, fixture.lookup.getEntityCount());
        final List<Entity> generated = new ArrayList<>();
        for (int i = 0; i < 101; ++i) {
            generated.add(fixture.cart(8, 8, 0));
        }
        fixture.lookup.addWorldGenChunkEntities(generated, new ChunkPos(0, 0));
        assertEquals(100, fixture.count(0, 0));
        assertNull(fixture.lookup.get(generated.getLast().getId()));
        assertTrue(generated.stream().noneMatch(Entity::isRemoved));
    }

    private static final class Fixture {
        final ServerLevel level = mock(ServerLevel.class);
        final TestLookup lookup;
        final List<Entity> tracked = new ArrayList<>();

        @SuppressWarnings("unchecked")
        Fixture() throws ReflectiveOperationException {
            final WorldConfiguration config = mock(WorldConfiguration.class);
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
            when(this.level.getMinSectionY()).thenReturn(-4);
            when(this.level.getMaxSectionY()).thenReturn(19);
            final AtomicInteger ids = new AtomicInteger();
            when(this.level.getNextEntityId()).thenAnswer(invocation -> ids.incrementAndGet());
            final LevelCallback<Entity> callback = mock(LevelCallback.class);
            this.lookup = new TestLookup(this.level, callback);
            when(this.level.moonrise$getEntityLookup()).thenReturn(this.lookup);
            doAnswer(invocation -> {
                final Entity entity = invocation.getArgument(0);
                this.tracked.add(entity);
                return null;
            }).when(callback).onTrackingStart(any());
        }

        Minecart cart(final int x, final int y, final int z) {
            final Minecart cart = new Minecart(EntityTypes.MINECART, this.level);
            cart.setPos(x, y, z);
            return cart;
        }

        List<Minecart> fill(final int chunkX, final int chunkZ, final int count) {
            final List<Minecart> carts = new ArrayList<>();
            for (int i = 0; i < count; ++i) {
                final Minecart cart = this.cart(chunkX * 16 + 8, 8, chunkZ * 16 + 8);
                assertTrue(this.lookup.addNewEntity(cart));
                carts.add(cart);
            }
            return carts;
        }

        int count(final int x, final int z) {
            final ChunkEntitySlices chunk = this.lookup.getChunk(x, z);
            return chunk == null ? 0 : chunk.getMinecartCount();
        }
    }

    private static final class TestLookup extends EntityLookup {
        TestLookup(final Level world, final LevelCallback<Entity> callback) { super(world, callback); }
        @Override protected Boolean blockTicketUpdates() { return null; }
        @Override protected void setBlockTicketUpdates(final Boolean value) { }
        @Override protected void checkThread(final int x, final int z, final String reason) { }
        @Override protected void checkThread(final Entity entity, final String reason) { }
        @Override protected ChunkEntitySlices createEntityChunk(final int x, final int z, final boolean transientChunk) {
            final ChunkEntitySlices chunk = new ChunkEntitySlices(this.world, x, z, FullChunkStatus.ENTITY_TICKING, null, -4, 19);
            this.addChunk(x, z, chunk);
            return chunk;
        }
        @Override protected void onEmptySlices(final int x, final int z) { this.removeChunk(x, z); }
        @Override protected void entitySectionChangeCallback(final Entity entity, final int oldX, final int oldY, final int oldZ, final int x, final int y, final int z) { }
        @Override protected void addEntityCallback(final Entity entity) { }
        @Override protected void removeEntityCallback(final Entity entity) { }
        @Override protected void entityStartLoaded(final Entity entity) { }
        @Override protected void entityEndLoaded(final Entity entity) { }
        @Override protected void entityStartTicking(final Entity entity) { }
        @Override protected void entityEndTicking(final Entity entity) { }
        @Override protected boolean screenEntity(final Entity entity, final boolean fromDisk, final boolean event) { return true; }
    }
}
