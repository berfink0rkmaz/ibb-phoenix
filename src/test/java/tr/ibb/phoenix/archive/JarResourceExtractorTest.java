package tr.ibb.phoenix.archive;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarResourceExtractorTest {
    private final JarResourceExtractor extractor = new JarResourceExtractor();

    @Test
    void copiesSpringBootResourcesIntoMavenResourceLayout(@TempDir Path outputDirectory)
            throws Exception {
        List<String> copied = extractor.copyResources(
                Path.of("fixtures/boot/fixture-boot.jar"),
                outputDirectory);

        Path applicationYaml = outputDirectory.resolve(
                "src/main/resources/application.yml");
        assertEquals(List.of("src/main/resources/application.yml"), copied);
        assertTrue(Files.isRegularFile(applicationYaml));
        assertTrue(Files.readString(applicationYaml).contains("fixture-boot"));
    }

    @Test
    void simpleJarWithNoResourcesProducesAnEmptyList(@TempDir Path outputDirectory)
            throws Exception {
        List<String> copied = extractor.copyResources(
                Path.of("fixtures/boot/fixture-simple.jar"),
                outputDirectory);

        assertTrue(copied.isEmpty());
    }

    @Test
    void preservesRuntimeMetaInfResourcesAndDropsRegeneratedMetadata(@TempDir Path temporaryDirectory)
            throws Exception {
        Path jar = temporaryDirectory.resolve("metadata.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            addEntry(output, "META-INF/services/example.Plugin", "example.impl.PluginImpl");
            addEntry(output, "META-INF/spring.factories", "example.Factory=example.impl.Factory");
            addEntry(output, "META-INF/persistence.xml", "<persistence/>");
            addEntry(output, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0");
            addEntry(output, "META-INF/maven/example/library/pom.xml", "<project/>");
            addEntry(output, "META-INF/EXAMPLE.SF", "signature");
            addEntry(output, "BOOT-INF/classes/META-INF/services/example.BootPlugin", "example.BootPluginImpl");
        }

        Path output = temporaryDirectory.resolve("project");
        List<String> copied = extractor.copyResources(jar, output);

        assertEquals(List.of(
                "src/main/resources/META-INF/persistence.xml",
                "src/main/resources/META-INF/services/example.BootPlugin",
                "src/main/resources/META-INF/services/example.Plugin",
                "src/main/resources/META-INF/spring.factories"), copied);
        assertTrue(Files.exists(output.resolve("src/main/resources/META-INF/services/example.Plugin")));
        assertFalse(Files.exists(output.resolve("src/main/resources/META-INF/MANIFEST.MF")));
        assertFalse(Files.exists(output.resolve("src/main/resources/META-INF/maven/example/library/pom.xml")));
        assertFalse(Files.exists(output.resolve("src/main/resources/META-INF/EXAMPLE.SF")));
    }

    private static void addEntry(JarOutputStream output, String name, String contents) throws Exception {
        output.putNextEntry(new JarEntry(name));
        output.write(contents.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        output.closeEntry();
    }
}
