package tr.ibb.phoenix.decompile;

/**
 * Classifies the stage that caused a decompilation failure.
 */
public enum DecompilationErrorType {
    INVALID_ARCHIVE,
    CLASS_DECOMPILATION,
    ENGINE,
    OUTPUT_IO
}
