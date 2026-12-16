package com.infernalsuite.asp.level.moonrise;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ca.spottedleaf.concurrentutil.executor.PrioritisedExecutor;
import ca.spottedleaf.concurrentutil.util.Priority;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.ChunkLoadTask;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.GenericDataLoadTask;
import com.infernalsuite.asp.level.SlimeInMemoryWorld;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A Slime chunk load that gets cancelled still reports back to its ChunkLoadTask (ASP #211): without the report
 * ChunkLoadTask#tryCompleteLoad is never called for the data part, the load hangs and the chunk is never served again.
 */
class ChunkDataLoadTaskCancelTest {

    private final PrioritisedExecutor.PrioritisedTask inner = mock(PrioritisedExecutor.PrioritisedTask.class);
    private final List<GenericDataLoadTask.TaskResult<ChunkAccess, Throwable>> reports = new ArrayList<>();
    private final AtomicReference<Runnable> scheduledWork = new AtomicReference<>();
    private ChunkDataLoadTask task;

    @BeforeAll
    static void bootstrapRegistries() {
        // Mocking the scheduler runs its static initializer, which registers ticket types.
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void buildTask() {
        ChunkTaskScheduler scheduler = mock(ChunkTaskScheduler.class);
        when(scheduler.createChunkTask(anyInt(), anyInt(), any(Runnable.class), any(Priority.class))).thenAnswer(call -> {
            scheduledWork.set(call.getArgument(2));
            return inner;
        });

        ServerLevel level = mock(ServerLevel.class);
        // The loading itself fails in the started case: the report then carries the error, which is enough to count it.
        level.slimeInstance = mock(SlimeInMemoryWorld.class);
        when(level.slimeInstance.getChunk(anyInt(), anyInt())).thenThrow(new IllegalStateException("load failed"));

        task = new ChunkDataLoadTask(mock(ChunkLoadTask.class), scheduler, level, 3, 4, Priority.NORMAL, reports::add);
    }

    @Test
    void a_cancel_that_wins_reports_back_so_the_load_can_complete() {
        when(inner.cancel()).thenReturn(true);

        boolean cancelled = task.cancel();

        assertTrue(cancelled);
        assertEquals(1, reports.size(), "the chunk load task must hear about the cancelled data part");
        assertNull(reports.get(0).left(), "a cancelled load carries no chunk");
        assertNull(reports.get(0).right(), "a cancelled load carries no error");
    }

    @Test
    void a_cancel_that_loses_to_a_started_task_leaves_the_report_to_the_task() {
        when(inner.cancel()).thenReturn(false);

        boolean cancelled = task.cancel();

        assertFalse(cancelled);
        assertEquals(0, reports.size(), "cancel() must not report for a task that already started");

        // The started task finishes by itself and reports exactly once.
        Runnable work = scheduledWork.get();
        assertNotNull(work);
        work.run();
        assertEquals(1, reports.size(), "onRun runs exactly once for a task that started");
        assertNotNull(reports.get(0).right(), "the report of the started task is its own result");
    }
}
