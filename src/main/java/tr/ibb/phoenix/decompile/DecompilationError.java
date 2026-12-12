package tr.ibb.phoenix.decompile;

import java.util.Objects;

/**
 * Describes one class or archive problem encountered during decompilation.
 */
public record DecompilationError(
        String entryName,
        DecompilationErrorType type,
        String message) {

    public DecompilationError {
        entryName = entryName == null ? "" : entryName;
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(message, "message must not be null");
    }
}
