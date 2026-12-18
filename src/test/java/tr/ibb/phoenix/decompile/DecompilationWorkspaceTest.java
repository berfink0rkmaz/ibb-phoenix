package tr.ibb.phoenix.decompile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecompilationWorkspaceTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void givesTheDecompilerOnlyApplicationClassesAndTheLibrariesAsReferences() throws Exception {
        Path classesJar;
        try (DecompilationWorkspace workspace =
                     DecompilationWorkspace.prepare(Path.of("fixtures/boot/fixture-boot.jar"))) {
            DecompilationInput input = workspace.input();
            classesJar = input.classesJar();

            assertEquals(List.of(
                    "tr/ibb/phoenix/fixture/boot/FixtureBootApplication.class",
                    "tr/ibb/phoenix/fixture/boot/FixtureController.class"), entries(classesJar));
            assertEquals(28, input.libraries().size());
            assertTrue(input.libraries().stream().allMatch(Files::isRegularFile));
            assertEquals("fixture-boot.jar", input.sourceName());
        }
        assertFalse(Files.exists(classesJar), "temporary files are deleted when the workspace closes");
    }

    @Test
    void includesInnerClassesAndNeverWritesTheSameEntryTwice() throws Exception {
        Path jar = jar(
                "BOOT-INF/classes/com/x/A.class",
                "BOOT-INF/classes/com/x/A$1.class",
                "BOOT-INF/classes/META-INF/versions/17/com/x/A.class",
                "org/springframework/boot/loader/JarLauncher.class");

        try (DecompilationWorkspace workspace = DecompilationWorkspace.prepare(jar)) {
            assertEquals(List.of("com/x/A$1.class", "com/x/A.class"), entries(workspace.input().classesJar()));
        }
    }

    @Test
    void keepsExtractedLibrariesInsideTheTemporaryFolder() throws Exception {
        Path jar = jar("BOOT-INF/classes/com/x/A.class", "BOOT-INF/lib/../../escape.jar", "BOOT-INF/lib/a.jar");

        try (DecompilationWorkspace workspace = DecompilationWorkspace.prepare(jar)) {
            Path classesFolder = workspace.input().classesJar().getParent();
            assertEquals(2, workspace.input().libraries().size());
            assertTrue(workspace.input().libraries().stream().allMatch(library -> library.startsWith(classesFolder)));
        }
    }

    private static List<String> entries(Path jar) throws Exception {
        try (JarFile jarFile = new JarFile(jar.toFile())) {
            return jarFile.stream().map(ZipEntry::getName).sorted().toList();
        }
    }

    private Path jar(String... entries) throws Exception {
        Path jar = Files.createTempFile(temporaryDirectory, "sample", ".jar");
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream output = new JarOutputStream(file)) {
            for (String entry : entries) {
                output.putNextEntry(new ZipEntry(entry));
                output.write(1);
                output.closeEntry();
            }
        }
        return jar;
    }
}
