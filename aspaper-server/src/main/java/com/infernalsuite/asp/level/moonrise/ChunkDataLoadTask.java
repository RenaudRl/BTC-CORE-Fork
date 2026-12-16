package com.infernalsuite.asp.level.moonrise;

import ca.spottedleaf.concurrentutil.executor.PrioritisedExecutor;
import ca.spottedleaf.concurrentutil.util.Priority;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.ChunkLoadTask;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.GenericDataLoadTask;
import com.infernalsuite.asp.api.world.SlimeChunk;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.LevelChunkTicks;
import org.slf4j.Logger;

import java.util.function.Consumer;

public final class ChunkDataLoadTask implements CommonLoadTask {

    private static final Logger LOGGER = LogUtils.getClassLogger();

    private final ChunkTaskScheduler scheduler;
    private final ServerLevel world;
    private final int chunkX;
    private final int chunkZ;
    private Consumer<GenericDataLoadTask.TaskResult<ChunkAccess, Throwable>> onRun;

    private PrioritisedExecutor.PrioritisedTask task;

    private final ChunkLoadTask chunkLoadTask;

    public ChunkDataLoadTask(ChunkLoadTask chunkLoadTask, final ChunkTaskScheduler scheduler, final ServerLevel world, final int chunkX,
                             final int chunkZ, final Priority priority, final Consumer<GenericDataLoadTask.TaskResult<ChunkAccess, Throwable>> onRun) {
        this.chunkLoadTask = chunkLoadTask;
        this.scheduler = scheduler;
        this.world = world;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.onRun = onRun;

        this.task = this.scheduler.createChunkTask(this.chunkX, this.chunkZ, () -> {
            try {
                SlimeChunk chunk = this.world.slimeInstance.getChunk(this.chunkX, this.chunkZ);
                this.onRun.accept(new GenericDataLoadTask.TaskResult<>(runOnMain(chunk), null));
            } catch (final Exception e) {
                LOGGER.error("ERROR", e);
                this.onRun.accept(new GenericDataLoadTask.TaskResult<>(null, e));
            }
        }, priority);
    }

    private ChunkAccess getEmptyChunk() {
        LevelChunkTicks<Block> blockLevelChunkTicks = new LevelChunkTicks<>();
        LevelChunkTicks<Fluid> fluidLevelChunkTicks = new LevelChunkTicks<>();

        return new ImposterProtoChunk(new LevelChunk(this.world, new ChunkPos(this.chunkX, this.chunkZ), UpgradeData.EMPTY, blockLevelChunkTicks, fluidLevelChunkTicks,
                0L, null, chunk -> {}, null), true);
    }

    private ChunkAccess runOnMain(final SlimeChunk data) {
        try {
            LevelChunk chunk = this.world.slimeInstance.createChunk(chunkX, chunkZ, data);
            this.world.slimeInstance.markReadable(chunkX, chunkZ); // BTC-CORE (6.7): an earlier failure of this position no longer applies
            return new ImposterProtoChunk(chunk, false);
        } catch (final Exception e) {
            // BTC-CORE (6.7): the empty chunk keeps the world going, but must never be stored over the data it stands
            // in for (it used to be, at its unload: blocks and mobs of the chunk lost for good).
            this.world.slimeInstance.markUnreadable(this.chunkX, this.chunkZ);
            LOGGER.error("Chunk {},{} of world {} could not be read: an empty chunk stands in for it and will not be stored, "
                    + "the stored data is kept. Repair or restore the world file to get the chunk back.",
                    this.chunkX, this.chunkZ, this.world.slimeInstance.getName(), e);
            return this.getEmptyChunk();
        }
    }

    @Override
    public Priority getPriority() {
        return this.task.getPriority();
    }

    @Override
    public void setPriority(Priority priority) {
        this.task.setPriority(priority);
    }

    @Override
    public void raisePriority(Priority priority) {
        this.task.raisePriority(priority);
    }

    @Override
    public void lowerPriority(Priority priority) {
        this.task.lowerPriority(priority);
    }

    @Override
    public boolean cancel() {
        // Like Moonrise's GenericDataLoadTask#cancel: a successful cancel must still report back, otherwise
        // ChunkLoadTask#tryCompleteLoad is never called for the chunk data and the load hangs forever.
        // The result is ignored by ChunkLoadTask once it is cancelled.
        // If the task already started executing, cancel() returns false and the task reports back itself.
        // Upstream: InfernalSuite/AdvancedSlimePaper #211 (1e56afcb01), kassiin.
        if (this.task.cancel()) {
            this.onRun.accept(new GenericDataLoadTask.TaskResult<>(null, null));
            return true;
        }
        return false;
    }

    public boolean schedule(boolean schedule) {
        this.scheduler.scheduleChunkTask(chunkX, chunkZ, this.task::execute);
        return true;
    }
}
