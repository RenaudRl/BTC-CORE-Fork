package org.bukkit.craftbukkit.scheduler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * After a drain the queue head of the Bukkit scheduler must be an empty sentinel: the last task it processed
 * (with its Runnable, so its plugin and class loader) used to stay reachable through the head until another
 * task was scheduled (PaperMC/Paper#14571, PaperMC/Paper#10029).
 */
class CraftSchedulerHeadTest {

    private Plugin plugin;
    private CraftScheduler scheduler;

    @BeforeEach
    void anEnabledPluginAndAnIdleScheduler() {
        this.plugin = mock(Plugin.class);
        when(this.plugin.isEnabled()).thenReturn(true);
        this.scheduler = new CraftScheduler(true); // true: no worker pool is started
    }

    private CraftTask head() throws ReflectiveOperationException {
        final Field head = CraftScheduler.class.getDeclaredField("head");
        head.setAccessible(true);
        return (CraftTask) head.get(this.scheduler);
    }

    @Test
    void the_head_keeps_no_task_after_a_drain() throws ReflectiveOperationException {
        this.scheduler.runTask(this.plugin, () -> { });

        this.scheduler.parsePending();

        final CraftTask head = this.head();
        assertEquals(-1, head.getTaskId(), "the head must be the empty sentinel, not the last drained task");
        assertNull(head.rTask, "the head must not retain the drained Runnable");
        assertNull(head.cTask, "the head must not retain a drained Consumer");
    }

    @Test
    void a_task_scheduled_after_a_drain_is_still_queued() throws ReflectiveOperationException {
        this.scheduler.runTask(this.plugin, () -> { });
        this.scheduler.parsePending();
        final AtomicInteger ran = new AtomicInteger();

        final int id = this.scheduler.runTask(this.plugin, ran::incrementAndGet).getTaskId();
        this.scheduler.parsePending();

        assertTrue(this.scheduler.pending.stream().anyMatch(task -> task.getTaskId() == id),
            "a task added after the head moved to the sentinel must reach the pending queue");
        assertEquals(2, this.scheduler.pending.size(), "the first task stays pending, the second joins it");
    }

    @Test
    void an_idle_drain_leaves_the_head_alone() throws ReflectiveOperationException {
        final CraftTask before = this.head();

        this.scheduler.parsePending();
        this.scheduler.parsePending();

        assertEquals(before, this.head(), "nothing was processed, the head must not move");
    }
}
