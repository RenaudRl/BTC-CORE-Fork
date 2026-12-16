package com.infernalsuite.asp.loaders.file;

import com.infernalsuite.asp.api.utils.SlimeFormat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/**
 * Dependency-free checks for {@link FileLoader}, in the fork's {@code main} + assertions idiom. A save truncated the
 * world file and wrote into it: a write that stopped half way (disk full, a stop that exits the JVM under the thread
 * that writes) left a world file that could not be read, and the island was lost.
 */
public final class FileLoaderCheck {

    private static final String ISLAND = "btcsky_isle_overworld_0001";

    private FileLoaderCheck() {
    }

    public static void main(final String[] args) throws Exception {
        aSaveThatStopsHalfWayLeavesTheOldWorldReadable();
        aSaveReplacesTheWorldWholly();
        aSaveLeavesNoOtherFileListedAsAWorld();
        anOrphanBesideAReadableWorldIsRemovedAtStart();
        anOrphanWithoutItsWorldIsKept();
        anOrphanBesideAWorldThatCannotBeReadIsKept();
        theTemporaryFileOfAWriteOfThisProcessIsLeftAlone();
        System.out.println("FileLoaderCheck: all checks passed");
    }

    // ------------------------------------------------------------------ 6.11: temporary files left by a crash

    /** When this process started, as the loader is told; a file written before it is a leftover of an earlier run. */
    private static final Instant STARTED = Instant.parse("2026-12-16T06:00:00Z");

    /** The temporary file a save writes beside the world, as a crash between its write and its move leaves it. */
    private static Path orphan(final Path directory, final Instant writtenAt) throws IOException {
        final Path temporary = directory.resolve(ISLAND + ".1a2b3c.slime.tmp");
        Files.write(temporary, bytes(7, 512));
        Files.setLastModifiedTime(temporary, FileTime.from(writtenAt));
        return temporary;
    }

    /** A world file the loader can read: the Slime header, then the rest. */
    private static byte[] slimeFile(final int seed) {
        final byte[] data = bytes(seed, 256);
        System.arraycopy(SlimeFormat.SLIME_HEADER, 0, data, 0, SlimeFormat.SLIME_HEADER.length);
        return data;
    }

    private static void anOrphanBesideAReadableWorldIsRemovedAtStart() throws Exception {
        final Path directory = Files.createTempDirectory("file-loader-check");
        final byte[] world = slimeFile(1);
        Files.write(directory.resolve(ISLAND + ".slime"), world);
        orphan(directory, STARTED.minusSeconds(3600));

        final FileLoader loader = new FileLoader(directory.toFile(), STARTED);

        check(listedFiles(directory).equals(List.of(ISLAND + ".slime")), "the leftover is removed at start, got " + listedFiles(directory));
        check(Arrays.equals(world, loader.readWorld(ISLAND)), "and the world file is untouched");
    }

    private static void anOrphanWithoutItsWorldIsKept() throws Exception {
        final Path directory = Files.createTempDirectory("file-loader-check");
        final Path temporary = orphan(directory, STARTED.minusSeconds(3600));

        new FileLoader(directory.toFile(), STARTED);

        check(Files.exists(temporary), "with no world file beside it, the temporary file may be the only copy: it is kept");
    }

    private static void anOrphanBesideAWorldThatCannotBeReadIsKept() throws Exception {
        final Path directory = Files.createTempDirectory("file-loader-check");
        Files.write(directory.resolve(ISLAND + ".slime"), new byte[0]); // truncated by a write in place, before 6.10
        final Path temporary = orphan(directory, STARTED.minusSeconds(3600));

        new FileLoader(directory.toFile(), STARTED);

        check(Files.exists(temporary), "beside a world file that cannot be read, the temporary file is kept");
    }

    private static void theTemporaryFileOfAWriteOfThisProcessIsLeftAlone() throws Exception {
        final Path directory = Files.createTempDirectory("file-loader-check");
        Files.write(directory.resolve(ISLAND + ".slime"), slimeFile(1));
        final Path temporary = orphan(directory, STARTED.plusSeconds(5)); // a save of this process, being written

        new FileLoader(directory.toFile(), STARTED);

        check(Files.exists(temporary), "a temporary file written since this process started belongs to a save under way: left alone");
    }

    /** A loader whose write dies half way, as a full disk or a JVM that exits does. */
    private static final class DyingLoader extends FileLoader {
        DyingLoader(final File directory) {
            super(directory);
        }

        @Override
        protected void writeFully(final Path file, final byte[] data) throws IOException {
            Files.write(file, Arrays.copyOf(data, data.length / 2));
            throw new IOException("the disk is full");
        }
    }

    private static void aSaveThatStopsHalfWayLeavesTheOldWorldReadable() throws Exception {
        final Path directory = Files.createTempDirectory("file-loader-check");
        final byte[] old = bytes(1, 4096);
        new FileLoader(directory.toFile()).saveWorld(ISLAND, old);

        try {
            new DyingLoader(directory.toFile()).saveWorld(ISLAND, bytes(2, 4096));
            throw new AssertionError("the failed save must be reported");
        } catch (final IOException expected) {
            check(expected.getMessage().contains("disk is full"), "the failure is the one of the write, got " + expected);
        }

        check(Arrays.equals(old, new FileLoader(directory.toFile()).readWorld(ISLAND)),
                "the world file is still the old one, whole, after a save that stopped half way");
        check(listedFiles(directory).equals(List.of(ISLAND + ".slime")),
                "and nothing is left behind, got " + listedFiles(directory));
    }

    private static void aSaveReplacesTheWorldWholly() throws Exception {
        final Path directory = Files.createTempDirectory("file-loader-check");
        final FileLoader loader = new FileLoader(directory.toFile());
        loader.saveWorld(ISLAND, bytes(1, 8192));
        final byte[] newer = bytes(2, 100);
        loader.saveWorld(ISLAND, newer);
        check(Arrays.equals(newer, loader.readWorld(ISLAND)), "a smaller world replaces a larger one without its tail");

        final Path fresh = Files.createTempDirectory("file-loader-check");
        new FileLoader(fresh.toFile()).saveWorld(ISLAND, newer);
        check(Arrays.equals(newer, new FileLoader(fresh.toFile()).readWorld(ISLAND)), "a world that did not exist is created");
    }

    private static void aSaveLeavesNoOtherFileListedAsAWorld() throws Exception {
        final Path directory = Files.createTempDirectory("file-loader-check");
        final FileLoader loader = new FileLoader(directory.toFile());
        loader.saveWorld(ISLAND, bytes(1, 64));
        check(loader.listWorlds().equals(List.of(ISLAND)), "only the world is listed, got " + loader.listWorlds());
        check(listedFiles(directory).equals(List.of(ISLAND + ".slime")), "and it is the only file, got " + listedFiles(directory));
    }

    private static List<String> listedFiles(final Path directory) {
        final String[] names = directory.toFile().list();
        final List<String> sorted = names == null ? List.of() : Arrays.stream(names).sorted().toList();
        return sorted;
    }

    private static byte[] bytes(final int seed, final int length) {
        final byte[] data = new byte[length];
        Arrays.fill(data, (byte) seed);
        return data;
    }

    private static void check(final boolean condition, final String what) {
        if (!condition) throw new AssertionError(what);
    }
}
