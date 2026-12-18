package tr.ibb.phoenix.decompile;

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
     * Decompiles the classes of {@code input} into {@code outputDirectory}/src/main/java. The
     * input's libraries are only used to resolve types. Problems are reported in the result,
     * never thrown.
     *
     * @return per-class success or failure details
     */
    DecompilationResult decompile(DecompilationInput input, Path outputDirectory);
}
