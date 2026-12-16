package com.infernalsuite.asp.loaders.file;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
        System.out.println("FileLoaderCheck: all checks passed");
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
