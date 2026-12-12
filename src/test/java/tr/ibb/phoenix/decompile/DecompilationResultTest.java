package tr.ibb.phoenix.decompile;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecompilationResultTest {
    @Test
    void representsPartialSuccessWithClassLevelErrors() {
        DecompilationError error = new DecompilationError(
                "legacy/Broken.class",
                DecompilationErrorType.CLASS_DECOMPILATION,
                "Unsupported bytecode instruction");

        DecompilationResult result = DecompilationResult.partialSuccess(
                "CFR",
                List.of("legacy/Working.java"),
                List.of(error));

        assertEquals(DecompilationStatus.PARTIAL_SUCCESS, result.status());
        assertEquals("legacy/Broken.class", result.errors().getFirst().entryName());
        assertEquals(1, result.generatedFiles().size());
    }

    @Test
    void requiresAnExplanationForFailure() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> DecompilationResult.failed("Vineflower", List.of()));

        assertTrue(exception.getMessage().contains("explain the failure"));
    }

    @Test
    void returnsImmutableOutcomeLists() {
        DecompilationResult result = DecompilationResult.success(
                "CFR",
                List.of("legacy/Working.java"));

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.generatedFiles().add("legacy/Other.java"));
    }
}
