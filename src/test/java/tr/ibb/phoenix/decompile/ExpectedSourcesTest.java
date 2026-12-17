package tr.ibb.phoenix.decompile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExpectedSourcesTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void mapsClassEntriesToTheSourceFilesADecompilerShouldWrite() throws Exception {
        Path jar = jarWith(
                "com/x/A.class",
                "com/x/A$1.class",
                "BOOT-INF/classes/com/y/B.class",
                "META-INF/versions/17/com/x/A.class",
                "application.yml");

        Map<String, String> expected = ExpectedSources.expectedSourceFiles(jar);

        // A$1 and the Java 17 copy of A both belong to A.java; the first entry seen is kept.
        assertEquals(Map.of(
                "src/main/java/com/x/A.java", "com/x/A.class",
                "src/main/java/com/y/B.java", "BOOT-INF/classes/com/y/B.class"), expected);
    }

    @Test
    void detectsWhetherTheJarContainsClassFiles() throws Exception {
        assertTrue(ExpectedSources.containsClassFiles(jarWith("com/x/A.class")));
        assertFalse(ExpectedSources.containsClassFiles(jarWith("application.yml", "META-INF/notes.txt")));
    }

    private Path jarWith(String... entryNames) throws Exception {
        Path jar = Files.createTempFile(temporaryDirectory, "sample", ".jar");
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream output = new JarOutputStream(file)) {
            for (String entryName : entryNames) {
                output.putNextEntry(new ZipEntry(entryName));
                output.write(new byte[]{1});
                output.closeEntry();
            }
        }
        return jar;
    }
}
