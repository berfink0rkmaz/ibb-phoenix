package tr.ibb.phoenix.decompile;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Shared contract implemented by each bytecode decompiler engine.
 */
public interface Decompiler {
    /**
     * Returns the stable display name for this engine, such as CFR or Vineflower.
     */
    String getName();

    /**
     * Decompiles classes from {@code inputJar} into {@code outputDirectory}.
     *
     * @return per-class success or failure details
     * @throws IOException when the input or output cannot be accessed
     */
    DecompilationResult decompile(Path inputJar, Path outputDirectory) throws IOException;
}
