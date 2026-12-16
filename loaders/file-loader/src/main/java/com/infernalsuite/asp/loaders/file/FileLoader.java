package com.infernalsuite.asp.loaders.file;

import com.infernalsuite.asp.api.exceptions.UnknownWorldException;
import com.infernalsuite.asp.api.loaders.SlimeLoader;
import com.infernalsuite.asp.api.utils.SlimeFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

public class FileLoader implements SlimeLoader {

    private static final FilenameFilter WORLD_FILE_FILTER = (dir, name) -> name.endsWith(".slime");
    private static final Logger LOGGER = LoggerFactory.getLogger(FileLoader.class);
    /** The end of the name of the file a save is written to before it is moved over the world file. */
    private static final String TEMPORARY_SUFFIX = ".slime.tmp";

    private final File worldDir;

    public FileLoader(File worldDir) throws IllegalStateException {
        this(worldDir, Instant.ofEpochMilli(ManagementFactory.getRuntimeMXBean().getStartTime()));
    }

    FileLoader(File worldDir, Instant processStart) throws IllegalStateException {
        this.worldDir = worldDir;

        if (worldDir.exists() && !worldDir.isDirectory()) {
            LOGGER.warn("A file named '{}' has been deleted, as this is the name used for the worlds directory.", worldDir.getName());
            if (!worldDir.delete()) throw new IllegalStateException("Failed to delete the file named '" + worldDir.getName() + "'.");
        }

        if (!worldDir.exists() && !worldDir.mkdirs()) throw new IllegalStateException("Failed to create the worlds directory.");
        removeOrphanedTemporaryFiles(processStart);
    }

    /**
     * BTC-CORE (6.11): a crash between the write of a save and its move ({@link #saveWorld}) leaves its temporary file
     * beside the world. It is never listed nor read, so it would stay forever. At start, one is removed only when it was
     * written before this process started (otherwise it belongs to a save under way, e.g. after a {@code /reload}) and
     * its world file is there and readable: that file is the last save that landed. Any other one is kept and reported in
     * ERROR - it may be the only copy of the world.
     */
    private void removeOrphanedTemporaryFiles(Instant processStart) {
        File[] temporaries = worldDir.listFiles((dir, name) -> name.endsWith(TEMPORARY_SUFFIX));
        if (temporaries == null) return;
        for (File temporary : temporaries) {
            try {
                if (Files.getLastModifiedTime(temporary.toPath()).toInstant().isAfter(processStart)) continue;
                String worldName = worldNameOf(temporary.getName());
                File world = worldName == null ? null : new File(worldDir, worldName + ".slime");
                if (world == null || !isReadableWorldFile(world)) {
                    LOGGER.error("The temporary file {} was left by a save that never completed, and {}: it is KEPT, as it may be the only "
                            + "copy of that world. Check it, then rename it to <world>.slime or delete it.", temporary,
                            world == null ? "no world name can be read from it" : "its world file " + world.getName() + " is missing or cannot be read");
                    continue;
                }
                Files.delete(temporary.toPath());
                LOGGER.warn("Removed the temporary file {}, left by a save of world {} that never completed; the world file is its last "
                        + "save that landed.", temporary.getName(), worldName);
            } catch (IOException failure) {
                LOGGER.error("Could not check or remove the temporary file {} left by a save that never completed.", temporary, failure);
            }
        }
    }

    /** {@code <world>.<hex>.slime.tmp}, as {@link #saveWorld} names it, gives {@code <world>}; anything else gives null. */
    private static String worldNameOf(String temporaryName) {
        String stem = temporaryName.substring(0, temporaryName.length() - TEMPORARY_SUFFIX.length());
        int dot = stem.lastIndexOf('.');
        return dot <= 0 ? null : stem.substring(0, dot);
    }

    /** Whether {@code world} can be read and starts as a Slime world does. Its content is not parsed here. */
    private static boolean isReadableWorldFile(File world) {
        if (!world.isFile()) return false;
        byte[] header = new byte[SlimeFormat.SLIME_HEADER.length];
        try (FileInputStream in = new FileInputStream(world)) {
            return in.readNBytes(header, 0, header.length) == header.length && Arrays.equals(header, SlimeFormat.SLIME_HEADER);
        } catch (IOException unreadable) {
            return false;
        }
    }

    @Override
    public byte[] readWorld(String worldName) throws UnknownWorldException, IOException {
        if (!worldExists(worldName)) {
            throw new UnknownWorldException(worldName);
        }

        try (FileInputStream fis = new FileInputStream(new File(worldDir, worldName + ".slime"))){
            return fis.readAllBytes();
        }
    }

    @Override
    public boolean worldExists(String worldName) {
        return new File(worldDir, worldName + ".slime").exists();
    }

    @Override
    public List<String> listWorlds() throws NotDirectoryException {
        String[] worlds = worldDir.list(WORLD_FILE_FILTER);

        if (worlds == null) {
            throw new NotDirectoryException(worldDir.getPath());
        }

        return Arrays.stream(worlds).map((c) -> c.substring(0, c.length() - 6)).collect(Collectors.toList());
    }

    @Override
    public void saveWorld(String worldName, byte[] serializedWorld) throws IOException {
        // BTC-CORE (6.10): written beside the world file, then moved over it in one step. Written in place, a write
        // that stopped half way (a full disk, a JVM that exits under the thread that writes) left a truncated world
        // file: the island was lost. The temporary file does not end in ".slime", so it is never listed as a world.
        Path target = new File(worldDir, worldName + ".slime").toPath();
        // Created like any file (the default permissions), not as createTempFile does (owner only): the world file keeps what it had.
        Path temporary = Files.createFile(worldDir.toPath().resolve(worldName + "." + Long.toHexString(System.nanoTime()) + TEMPORARY_SUFFIX));
        try {
            writeFully(temporary, serializedWorld);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException notAtomic) {
                LOGGER.warn("The file system of {} cannot replace a file atomically: world {} is replaced in two steps.", worldDir, worldName);
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary); // only there when the write or the move failed
        }
    }

    /** Writes {@code data} to {@code file}, creating or truncating it, and has it reach the disk before it returns. */
    protected void writeFully(Path file, byte[] data) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(data);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
    }

    @Override
    public void deleteWorld(String worldName) throws UnknownWorldException, IOException {
        if (!worldExists(worldName)) {
            throw new UnknownWorldException(worldName);
        } else {
            if (!new File(worldDir, worldName + ".slime").delete()) {
                throw new IOException("Failed to delete the world file. File#delete() returned false.");
            }
        }
    }
}
