package tr.ibb.phoenix.decompile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CfrDecompilerTest {
    private final CfrDecompiler decompiler = new CfrDecompiler();

    @Test
    void decompilesSimpleJarIntoMavenSourceLayout(@TempDir Path outputDirectory) {
        DecompilationResult result = decompiler.decompile(
                DecompilationInput.of(Path.of("fixtures/boot/fixture-simple.jar")),
                outputDirectory);

        assertEquals("CFR", result.decompilerName());
        assertEquals(DecompilationStatus.SUCCESS, result.status());
        assertEquals(6, result.generatedFiles().size());
        assertTrue(result.generatedFiles().stream()
                .allMatch(file -> file.startsWith("src/main/java/")));
        assertTrue(Files.exists(outputDirectory.resolve(
                "src/main/java/tr/ibb/phoenix/fixture/simple/GreetingService.java")));
    }

    @Test
    void reportsClassCfrCannotTranslateAlongsideSuccessfulSources(@TempDir Path tempDir)
            throws Exception {
        Path inputJar = tempDir.resolve("partially-broken.jar");
        createJarWithBrokenClass(inputJar);

        DecompilationResult result = decompiler.decompile(
                DecompilationInput.of(inputJar),
                tempDir.resolve("output"));

        assertEquals(DecompilationStatus.PARTIAL_SUCCESS, result.status());
        assertTrue(result.generatedFiles().size() >= 1);
        assertTrue(result.errors().stream().anyMatch(error ->
                error.type() == DecompilationErrorType.CLASS_DECOMPILATION
                        && error.entryName().contains("Broken")));
    }

    @Test
    void namesClassErrorsByTheirClassFileLikeVineflower() {
        assertEquals("tr/ibb/phoenix/decompile/DecompilationFailureMarker.class",
                CfrDecompiler.entryNameOf("tr.ibb.phoenix.decompile", "DecompilationFailureMarker"));
        assertEquals("Main.class", CfrDecompiler.entryNameOf("", "Main"));
        assertEquals("Main.class", CfrDecompiler.entryNameOf(null, "Main"));
    }

    private static void createJarWithBrokenClass(Path outputJar) throws Exception {
        try (ZipFile input = new ZipFile("fixtures/boot/fixture-simple.jar");
             JarOutputStream output =
                     new JarOutputStream(Files.newOutputStream(outputJar))) {
            Enumeration<? extends ZipEntry> entries = input.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".class")) {
                    continue;
                }
                output.putNextEntry(new JarEntry(entry.getName()));
                try (InputStream classBytes = input.getInputStream(entry)) {
                    classBytes.transferTo(output);
                }
                output.closeEntry();
            }

            output.putNextEntry(new JarEntry("broken/Broken.class"));
            output.write(new byte[] {0, 1, 2, 3});
            output.closeEntry();
        }
    }

    @Test
    void reportsMissingInputAsFailedResult() {
        DecompilationResult result = decompiler.decompile(
                DecompilationInput.of(Path.of("fixtures/simple/missing.jar")),
                Path.of("target/cfr-output"));

        assertEquals(DecompilationStatus.FAILED, result.status());
        assertEquals(
                DecompilationErrorType.INVALID_ARCHIVE,
                result.errors().getFirst().type());
    }
}
