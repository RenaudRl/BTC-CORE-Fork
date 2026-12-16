package dev.btc.core.slime;

import ca.spottedleaf.moonrise.patches.chunk_system.level.entity.ChunkEntitySlices;
import com.infernalsuite.asp.Converter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minecraft.core.UUIDUtil;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.storage.TagValueOutput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * BTC-CORE (6.4): what a Slime world stores of the entities that stood in a transient entity chunk, one that Moonrise makes for
 * entities added to a chunk whose entity data was never loaded. Moonrise merges those entities into the file when that chunk
 * unloads; the Slime world cuts every write of that file, and the entities were unloaded and gone.
 */
public final class TransientEntities {

    private static final Logger LOGGER = LoggerFactory.getLogger(TransientEntities.class);

    private TransientEntities() {
    }

    /**
     * The entities of {@code slices} that the unload is about to remove (those Moonrise itself would save), as saved tags. One that
     * cannot be saved is counted and logged, and the others are saved all the same: this runs inside an unload batch, and an
     * exception out of it would abort the unload of every chunk after this one.
     */
    public static List<CompoundBinaryTag> save(ChunkPos pos, ChunkEntitySlices slices, String worldName) {
        List<CompoundBinaryTag> saved = new ArrayList<>();
        try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(ChunkAccess.problemPath(pos), LOGGER)) {
            for (Entity entity : slices.getAllEntities()) {
                if (entity.isRemoved() || !entity.shouldBeSaved()) continue; // as ChunkEntitySlices#save and #unload
                try {
                    TagValueOutput output = TagValueOutput.createWithContext(reporter, entity.registryAccess());
                    if (!entity.save(output)) continue; // not an entity that is ever written (a player, a non persistent one)
                    CompoundBinaryTag tag = Converter.convertTag(output.buildResult());
                    String unwritable = NbtStrings.firstUnwritable(tag);
                    if (unwritable != null) throw new IllegalStateException("its data holds a " + unwritable + ", more than the NBT format can write");
                    saved.add(tag);
                } catch (RuntimeException failure) {
                    EntitySaveFailures.lost();
                    LOGGER.warn("Entity {} {} at {} in world {} (chunk {}) stood in a chunk whose entity data was not loaded and could not be "
                            + "saved: it is not stored.", entity.getType(), entity.getUUID(), entity.position(), worldName, pos, failure);
                }
            }
        }
        return saved;
    }

    /** {@code stored} with {@code added} in it: an entity whose UUID is already there replaces it, the others are appended. A new, mutable list. */
    public static List<CompoundBinaryTag> merge(List<CompoundBinaryTag> stored, List<CompoundBinaryTag> added) {
        List<CompoundBinaryTag> merged = new ArrayList<>(stored);
        for (CompoundBinaryTag entity : added) {
            UUID id = uuidOf(entity);
            int same = -1;
            if (id != null) {
                for (int i = 0; i < merged.size(); i++) {
                    if (id.equals(uuidOf(merged.get(i)))) {
                        same = i;
                        break;
                    }
                }
            }
            if (same >= 0) merged.set(same, entity);
            else merged.add(entity);
        }
        return merged;
    }

    private static UUID uuidOf(CompoundBinaryTag entity) {
        int[] ints = entity.getIntArray("UUID");
        return ints.length == 4 ? UUIDUtil.uuidFromIntArray(ints) : null;
    }
}
