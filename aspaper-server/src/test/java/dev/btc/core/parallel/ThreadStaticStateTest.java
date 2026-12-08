package dev.btc.core.parallel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import io.papermc.paper.event.block.BlockLockCheckEvent;
import net.minecraft.SharedConstants;
import net.minecraft.core.Rotations;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.structure.structures.StrongholdPieces;
import net.minecraft.world.level.storage.CommandStorage;
import net.minecraft.world.phys.Vec3;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Statics that vanilla, CraftBukkit and Paper use to hand a value down one call, and that two world
 * threads would otherwise share (a bucket's result stack, the "skip validation" flag of Rotations, the
 * piece table of a stronghold being generated). Each case is two threads that never exchange a result:
 * what one thread leaves in the slot must be invisible to the other.
 *
 * <p>The slots are private statics, so the cases read them by reflection through {@link #slotOf}, which
 * works whether the field is a plain static or a {@link ThreadLocal}. Nothing here needs a world: the
 * bucket case runs the real {@code BucketItem.getEmptySuccessItem}, the consumer of that slot.
 */
class ThreadStaticStateTest {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void a_bucket_emptied_on_one_thread_never_hands_its_result_to_another_thread() throws Exception {
        Field slot = BucketItem.class.getDeclaredField("itemLeftInHandAfterPlayerBucketEmptyEvent");
        ItemStack theOtherPlayersItem = mock(ItemStack.class);
        ItemStack bucketOfB = mock(ItemStack.class);
        Player player = creativePlayer();

        // Thread A has just run PlayerBucketEmptyEvent: its result stack waits in the slot.
        // Thread B empties its own bucket in the meantime; with no event result of its own, B keeps its stack.
        ItemStack seenByB = betweenTwoThreads(
            () -> write(slot, theOtherPlayersItem),
            () -> BucketItem.getEmptySuccessItem(bucketOfB, player)
        ).second();

        assertSame(bucketOfB, seenByB, "thread B received the result stack left by thread A (item dupe)");
    }

    @Test
    void the_result_stack_of_a_bucket_stays_with_the_thread_that_left_it() throws Exception {
        Field slot = BucketItem.class.getDeclaredField("itemLeftInHandAfterPlayerBucketEmptyEvent");
        ItemStack mine = mock(ItemStack.class);
        ItemStack bucketOfB = mock(ItemStack.class);
        Player player = creativePlayer();
        ItemStack bucketOfA = mock(ItemStack.class);

        // Thread A leaves its stack, thread B empties a bucket, then thread A consumes its own stack.
        var result = betweenTwoThreads(
            () -> write(slot, mine),
            () -> BucketItem.getEmptySuccessItem(bucketOfB, player),
            () -> BucketItem.getEmptySuccessItem(bucketOfA, player)
        );

        assertSame(mine, result.third(), "thread A lost the result stack it left (item loss)");
    }

    @Test
    void the_rotations_validation_bypass_of_one_thread_does_not_switch_validation_off_for_another() throws Exception {
        Field slot = Rotations.class.getDeclaredField("SKIP_VALIDATION");

        // Thread A is inside Rotations.createWithoutValidityChecks; thread B builds a Rotations from user data.
        Rotations builtByB = betweenTwoThreads(
            () -> write(slot, Boolean.TRUE),
            () -> new Rotations(Float.NaN, 400.0F, Float.POSITIVE_INFINITY)
        ).second();

        assertEquals(0.0F, builtByB.x());
        assertEquals(40.0F, builtByB.y());
        assertEquals(0.0F, builtByB.z());
    }

    @Test
    void two_threads_generating_strongholds_never_share_a_piece_table() throws Exception {
        Field slot = StrongholdPieces.class.getDeclaredField("currentPieces");

        // Each thread starts a stronghold: its table of pieces (with their placement counters) is its own.
        var tables = betweenTwoThreads(
            () -> {
                StrongholdPieces.resetPieces();
                return read(slot);
            },
            () -> {
                StrongholdPieces.resetPieces();
                return read(slot);
            }
        );

        List<?> first = (List<?>) tables.first();
        List<?> second = (List<?>) tables.second();
        assertNotNull(first);
        assertNotNull(second);
        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            assertNotSame(first.get(i), second.get(i), "piece weight " + i + " is shared by both threads");
        }
    }

    @Test
    void the_imposed_stronghold_piece_and_the_total_weight_of_one_thread_are_invisible_to_another() throws Exception {
        Field imposed = StrongholdPieces.class.getDeclaredField("imposedPiece");
        Field total = StrongholdPieces.class.getDeclaredField("totalWeight");

        Object seenImposed = betweenTwoThreads(() -> write(imposed, Object.class), () -> read(imposed)).second();
        Object seenTotal = betweenTwoThreads(() -> write(total, 4242), () -> read(total)).second();

        assertEquals(null, seenImposed, "thread B sees the piece imposed by thread A");
        org.junit.jupiter.api.Assertions.assertNotEquals(4242, seenTotal, "thread B sees the total weight of thread A");
    }

    @Test
    void the_command_storage_namespaces_are_safe_to_read_and_fill_from_every_world_thread() throws Exception {
        Field namespaces = CommandStorage.class.getDeclaredField("namespaces");

        // A plain HashMap here can lose a container or loop forever when two world threads resize it together.
        namespaces.setAccessible(true);
        Object map = namespaces.get(new CommandStorage(null)); // the storage is only touched once a namespace is read
        assertTrue(map instanceof ConcurrentMap, "namespaces is a " + map.getClass().getName());
    }

    @Test
    void a_chest_lock_notification_left_by_one_thread_is_never_sent_by_another_thread() throws Exception {
        Field slot = CraftEventFactory.class.getDeclaredField("LAST_BLOCK_LOCK_CHECK_EVENT");
        BlockLockCheckEvent leftByA = mock(BlockLockCheckEvent.class);

        // Thread A was denied by a lock and has not yet reached sendChestLockedNotifications; thread B opens its own chest.
        boolean notifiedForB = betweenTwoThreads(
            () -> write(slot, leftByA),
            () -> CraftEventFactory.sendChestLockedNotifications(Vec3.ZERO)
        ).second();

        assertFalse(notifiedForB, "thread B sent the lock notification of thread A (wrong player, wrong chest)");
    }

    @Test
    void a_chest_lock_notification_is_consumed_once_by_the_thread_that_left_it() throws Exception {
        Field slot = CraftEventFactory.class.getDeclaredField("LAST_BLOCK_LOCK_CHECK_EVENT");
        BlockLockCheckEvent mine = mock(BlockLockCheckEvent.class);

        var result = betweenTwoThreads(
            () -> write(slot, mine),
            () -> CraftEventFactory.sendChestLockedNotifications(Vec3.ZERO),
            () -> {
                boolean first = CraftEventFactory.sendChestLockedNotifications(Vec3.ZERO);
                return first && !CraftEventFactory.sendChestLockedNotifications(Vec3.ZERO);
            }
        );

        assertTrue(result.third(), "thread A lost its notification, or sent it twice");
    }

    @Test
    void the_command_storage_contents_of_a_namespace_are_safe_to_fill_from_every_world_thread() throws Exception {
        Class<?> container = Class.forName("net.minecraft.world.level.storage.CommandStorage$Container");
        var constructor = container.getDeclaredConstructor();
        constructor.setAccessible(true);
        Field storage = container.getDeclaredField("storage");
        storage.setAccessible(true);

        // Container.put mutates this map from /data modify on any world thread: a HashMap loses entries when resized concurrently.
        Object map = storage.get(constructor.newInstance());
        assertTrue(map instanceof ConcurrentMap, "storage is a " + map.getClass().getName());
    }

    // --- plumbing -------------------------------------------------------------------------------------

    /** A player for whom getEmptySuccessItem returns the stack it is given (no new ItemStack, so no item components needed). */
    private static Player creativePlayer() {
        Player player = mock(Player.class);
        when(player.hasInfiniteMaterials()).thenReturn(true);
        return player;
    }

    private record Three<A, B, C>(A first, B second, C third) {
    }

    private record Two<A, B>(A first, B second) {
    }

    /** Runs {@code a}, then {@code b} while {@code a}'s thread is still alive; nothing is passed between them. */
    private static <A, B> Two<A, B> betweenTwoThreads(Callable<A> a, Callable<B> b) throws Exception {
        Three<A, B, Object> r = betweenTwoThreads(a, b, () -> null);
        return new Two<>(r.first(), r.second());
    }

    /**
     * Thread A runs {@code a}, then waits; thread B runs {@code b}; thread A resumes with {@code aAgain}.
     * The two threads are both alive and overlapping, as two world threads are.
     */
    private static <A, B, C> Three<A, B, C> betweenTwoThreads(Callable<A> a, Callable<B> b, Callable<C> aAgain)
        throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch aDone = new CountDownLatch(1);
        CountDownLatch bDone = new CountDownLatch(1);
        try {
            var futureA = pool.submit(() -> {
                A first = a.call();
                aDone.countDown();
                bDone.await(30, TimeUnit.SECONDS);
                return new Object[] {first, aAgain.call()};
            });
            var futureB = pool.submit(() -> {
                aDone.await(30, TimeUnit.SECONDS);
                try {
                    return b.call();
                } finally {
                    bDone.countDown();
                }
            });
            B second = futureB.get(60, TimeUnit.SECONDS);
            Object[] fromA = futureA.get(60, TimeUnit.SECONDS);
            @SuppressWarnings("unchecked")
            A first = (A) fromA[0];
            @SuppressWarnings("unchecked")
            C third = (C) fromA[1];
            return new Three<>(first, second, third);
        } finally {
            pool.shutdownNow();
        }
    }

    /** The calling thread's view of a private static slot, plain static or ThreadLocal alike. */
    private static Object read(Field slot) throws ReflectiveOperationException {
        slot.setAccessible(true);
        Object value = slot.get(null);
        return value instanceof ThreadLocal<?> local ? local.get() : value;
    }

    @SuppressWarnings("unchecked")
    private static Object write(Field slot, Object value) throws ReflectiveOperationException {
        slot.setAccessible(true);
        Object current = slot.get(null);
        if (current instanceof ThreadLocal<?> local) {
            ((ThreadLocal<Object>) local).set(value);
        } else {
            slot.set(null, value);
        }
        return value;
    }
}
