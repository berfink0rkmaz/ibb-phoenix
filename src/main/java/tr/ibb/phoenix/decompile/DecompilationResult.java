package tr.ibb.phoenix.decompile;

import java.util.List;
import java.util.Objects;

/**
 * Summarizes one decompiler run, including generated files and any errors.
 */
public record DecompilationResult(
        String decompilerName,
        DecompilationStatus status,
        List<String> generatedFiles,
        List<DecompilationError> errors) {

    public DecompilationResult {
        Objects.requireNonNull(decompilerName, "decompilerName must not be null");
        Objects.requireNonNull(status, "status must not be null");
        generatedFiles = List.copyOf(generatedFiles);
        errors = List.copyOf(errors);

        if (status == DecompilationStatus.SUCCESS && !errors.isEmpty()) {
            throw new IllegalArgumentException("Successful results cannot contain errors");
        }
        if (status == DecompilationStatus.PARTIAL_SUCCESS
                && (generatedFiles.isEmpty() || errors.isEmpty())) {
            throw new IllegalArgumentException(
                    "Partial success requires generated files and at least one error");
        }
        if (status == DecompilationStatus.FAILED && errors.isEmpty()) {
            throw new IllegalArgumentException("Failed results must explain the failure");
        }
    }

    public static DecompilationResult success(
            String decompilerName,
            List<String> generatedFiles) {
        return new DecompilationResult(
                decompilerName,
                DecompilationStatus.SUCCESS,
                generatedFiles,
                List.of());
    }

    public static DecompilationResult partialSuccess(
            String decompilerName,
            List<String> generatedFiles,
            List<DecompilationError> errors) {
        return new DecompilationResult(
                decompilerName,
                DecompilationStatus.PARTIAL_SUCCESS,
                generatedFiles,
                errors);
    }

    public static DecompilationResult failed(
            String decompilerName,
            List<DecompilationError> errors) {
        return new DecompilationResult(
                decompilerName,
                DecompilationStatus.FAILED,
                List.of(),
                errors);
    }
}
