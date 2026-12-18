package tr.ibb.phoenix.decompile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VineflowerDecompilerTest {
    private final VineflowerDecompiler decompiler = new VineflowerDecompiler();

    @Test
    void decompilesSimpleJarIntoMavenSourceLayout(@TempDir Path outputDirectory) {
        DecompilationResult result = decompiler.decompile(
                DecompilationInput.of(Path.of("fixtures/boot/fixture-simple.jar")), outputDirectory);

        assertEquals("Vineflower", result.decompilerName());
        assertEquals(DecompilationStatus.SUCCESS, result.status());
        assertEquals(6, result.generatedFiles().size());
        assertTrue(result.generatedFiles().stream()
                .allMatch(file -> file.startsWith("src/main/java/")));
        assertTrue(Files.exists(outputDirectory.resolve(
                "src/main/java/tr/ibb/phoenix/fixture/simple/GreetingService.java")));
    }

    @Test
    void reportsMissingInputAsFailedResult() {
        DecompilationResult result = decompiler.decompile(
                DecompilationInput.of(Path.of("fixtures/simple/missing.jar")),
                Path.of("target/vineflower-output"));

        assertEquals(DecompilationStatus.FAILED, result.status());
        assertEquals(DecompilationErrorType.INVALID_ARCHIVE,
                result.errors().getFirst().type());
    }
}
