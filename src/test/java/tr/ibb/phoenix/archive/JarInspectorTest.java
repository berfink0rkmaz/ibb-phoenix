package tr.ibb.phoenix.archive;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarInspectorTest {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final JarInspector inspector = new JarInspector();

    @Test
    void listsClassesResourcesAndMetaInfAsJson(@TempDir Path tempDir) throws Exception {
        Path jarPath = tempDir.resolve("sample.jar");
        createSampleJar(jarPath);

        JarContents contents = inspector.inspect(jarPath);
        assertEquals("sample.jar", contents.jarName());
        assertEquals(
                java.util.List.of("org/example/Sample.class"),
                contents.classFiles());
        assertEquals(
                java.util.List.of("config/application.yml"),
                contents.resourceFiles());
        assertEquals(
                java.util.List.of("META-INF/MANIFEST.MF"),
                contents.metaInfEntries());

        JsonNode json = objectMapper.readTree(inspector.inspectAsJson(jarPath));
        assertEquals("sample.jar", json.get("jarName").asText());
        assertEquals(1, json.get("classFiles").size());
        assertEquals(1, json.get("resourceFiles").size());
        assertEquals(1, json.get("metaInfEntries").size());
    }

    @Test
    void listsAllClassesFromSimpleFixture() throws Exception {
        Path fixture = Path.of("fixtures/boot/fixture-simple.jar");

        JarContents contents = inspector.inspect(fixture);

        assertEquals(6, contents.classFiles().size());
        assertTrue(contents.metaInfEntries().contains("META-INF/MANIFEST.MF"));
        assertTrue(contents.resourceFiles().isEmpty());
    }

    @Test
    void keepsTheFullInventoryButListsOnlyApplicationClassesSeparately() throws Exception {
        JarContents contents = inspector.inspect(Path.of("fixtures/boot/fixture-boot.jar"));

        // The inventory still shows everything in the JAR, including Spring Boot's launcher.
        assertEquals(70, contents.classFiles().size());
        assertEquals(2, contents.applicationClasses().size());
        assertTrue(contents.applicationClasses().stream().allMatch(ApplicationClassEntry::topLevel));
        assertTrue(contents.skippedVersionedClasses().isEmpty());
    }

    private static void createSampleJar(Path jarPath) throws IOException {
        try (JarOutputStream output =
                     new JarOutputStream(Files.newOutputStream(jarPath))) {
            addEntry(output, "org/example/Sample.class");
            addEntry(output, "config/application.yml");
            addEntry(output, "META-INF/MANIFEST.MF");
        }
    }

    private static void addEntry(JarOutputStream output, String name) throws IOException {
        output.putNextEntry(new JarEntry(name));
        output.write(0);
        output.closeEntry();
    }
}
