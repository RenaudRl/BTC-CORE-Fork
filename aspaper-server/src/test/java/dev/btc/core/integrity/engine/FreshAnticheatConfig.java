package dev.btc.core.integrity.engine;

import dev.btc.core.config.AnticheatConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Loads {@code anticheat.yml} from a directory, so a test starts from the delivered values whatever ran before it. */
final class FreshAnticheatConfig {

    // identity.server-id is set so that init() has no reason to log through a server that is not there.
    private static final String IDENTITY = "identity:\n  server-id: test\n";

    private FreshAnticheatConfig() {
    }

    /** Loads a file made of {@code overrides} (YAML, may be empty) and returns it, as {@code init} wrote it back. */
    static Path load(final Path dir, final String overrides) throws IOException {
        final Path file = dir.resolve("anticheat.yml");
        Files.writeString(file, IDENTITY + overrides);
        AnticheatConfig.init(file.toFile());
        return file;
    }

    /** The delivered defaults. */
    static Path load(final Path dir) throws IOException {
        return load(dir, "");
    }
}
