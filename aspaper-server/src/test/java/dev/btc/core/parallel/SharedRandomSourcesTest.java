package dev.btc.core.parallel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.entity.EnchantingTableBlockEntity;
import org.bukkit.craftbukkit.inventory.CraftItemFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * {@code RandomSource.create()} throws when two threads advance it at once, and the worlds of
 * parallel-world-ticking run on one thread each. A random source held in a static is shared by all of
 * them: the animation of an enchanting table and the Bukkit item factory must survive that.
 */
class SharedRandomSourcesTest {

    private static final int THREADS = 4;
    private static final int DRAWS = 200_000;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void the_random_of_enchanting_tables_survives_worlds_drawing_at_once() throws Exception {
        assertEquals(0, failuresWhenShared(staticSource(EnchantingTableBlockEntity.class, "RANDOM")));
    }

    @Test
    void the_random_of_the_bukkit_item_factory_survives_threads_drawing_at_once() throws Exception {
        assertEquals(0, failuresWhenShared(staticSource(CraftItemFactory.class, "randomSource")));
    }

    @Test
    void the_thread_local_source_gives_every_thread_values_in_range() throws Exception {
        assertEquals(0, failuresWhenShared(ThreadLocalRandomSource.INSTANCE));
        assertTrue(ThreadLocalRandomSource.INSTANCE.nextInt(7, 9) < 9);
    }

    // --- plumbing -------------------------------------------------------------------------------------

    private static RandomSource staticSource(Class<?> owner, String field) throws ReflectiveOperationException {
        Field f = owner.getDeclaredField(field);
        f.setAccessible(true);
        return (RandomSource) f.get(null);
    }

    /** How many of the threads drawing from {@code source} together failed. */
    private static int failuresWhenShared(RandomSource source) throws InterruptedException {
        ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();
        CountDownLatch go = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);
        for (int t = 0; t < THREADS; t++) {
            Thread.ofPlatform().start(() -> {
                try {
                    go.await();
                    for (int i = 0; i < DRAWS; i++) {
                        int value = source.nextInt(40);
                        if (value < 0 || value >= 40) throw new AssertionError("out of range: " + value);
                    }
                } catch (Throwable e) {
                    failures.add(e);
                } finally {
                    done.countDown();
                }
            });
        }
        go.countDown();
        assertTrue(done.await(60, TimeUnit.SECONDS), "the drawing threads did not finish");
        return failures.size();
    }
}
