package io.papermc.paper.threadedregions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A retired entity scheduler is never ticked again, so the delayed tasks it still holds can only keep things
 * alive: a task closing over a player kept that player reachable for as long as the retired entity itself was
 * (PaperMC/Paper#14464).
 */
class EntitySchedulerRetireTest {

    private EntityScheduler scheduler;

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void aSchedulerOfAnEntity() {
        final Entity handle = mock(Entity.class);
        final CraftEntity entity = mock(CraftEntity.class);
        when(entity.getHandleRaw()).thenReturn(handle);
        this.scheduler = new EntityScheduler(entity);
    }

    /** Schedules a delayed task whose only reference to the returned payload is its own closure. */
    private WeakReference<Object> scheduleATaskHoldingAPayload() {
        final Object payload = new Object();
        final Consumer<Entity> run = entity -> payload.hashCode();
        assertTrue(this.scheduler.schedule(run, null, 20L));
        return new WeakReference<>(payload);
    }

    private static boolean collectedWithinAFewCycles(final WeakReference<?> reference) throws InterruptedException {
        for (int attempt = 0; attempt < 50 && reference.get() != null; attempt++) {
            System.gc();
            Thread.sleep(20L);
        }
        return reference.get() == null;
    }

    @Test
    void a_retired_scheduler_no_longer_holds_what_its_delayed_tasks_captured() throws InterruptedException {
        final WeakReference<Object> payload = this.scheduleATaskHoldingAPayload();

        this.scheduler.retire();

        assertTrue(collectedWithinAFewCycles(payload),
            "the delayed task of a retired scheduler must not keep its closure alive");
    }

    @Test
    void retiring_still_hands_every_delayed_task_to_its_retired_callback_once() {
        final AtomicInteger retired = new AtomicInteger();
        final AtomicInteger ran = new AtomicInteger();
        this.scheduler.schedule(entity -> ran.incrementAndGet(), entity -> retired.incrementAndGet(), 5L);
        this.scheduler.schedule(entity -> ran.incrementAndGet(), entity -> retired.incrementAndGet(), 40L);
        this.scheduler.schedule(entity -> ran.incrementAndGet(), null, 40L);

        this.scheduler.retire();

        assertEquals(2, retired.get(), "each delayed task with a retired callback is told, once");
        assertEquals(0, ran.get(), "no delayed task runs after the retirement");
    }

    @Test
    void a_retired_scheduler_refuses_new_tasks() {
        this.scheduler.retire();

        assertFalse(this.scheduler.schedule(entity -> { }, null, 1L));
    }
}
