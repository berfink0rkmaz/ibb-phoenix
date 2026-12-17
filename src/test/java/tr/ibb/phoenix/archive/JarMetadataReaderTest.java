package tr.ibb.phoenix.archive;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarMetadataReaderTest {
    private final JarMetadataReader reader = new JarMetadataReader();

    @Test
    void readsMavenCoordinatesAndManifestFromSpringBootFixture() throws Exception {
        JarMetadata metadata =
                reader.read(Path.of("fixtures/boot/fixture-boot.jar"));

        assertEquals("tr.ibb.phoenix.fixture", metadata.groupId());
        assertEquals("fixture-boot", metadata.artifactId());
        assertEquals("1.0.0", metadata.version());
        assertEquals(
                "META-INF/maven/tr.ibb.phoenix.fixture/fixture-boot/pom.properties",
                metadata.pomPropertiesEntry());
        assertEquals("fixture-boot",
                metadata.manifestAttributes().get("Implementation-Title"));
        assertEquals("1.0.0",
                metadata.manifestAttributes().get("Implementation-Version"));
        assertEquals(
                "tr.ibb.phoenix.fixture.boot.FixtureBootApplication",
                metadata.manifestAttributes().get("Start-Class"));
        assertTrue(metadata.manifestAttributes().containsKey("Spring-Boot-Version"));
    }

    @TempDir
    Path temporaryDirectory;

    @Test
    void doesNotGuessWhenSeveralPomPropertiesDoNotMatchTheJar() throws Exception {
        // A shaded JAR whose manifest shows a display name instead of an artifactId.
        Path jar = shadedJar("app.jar", "İBB Phoenix");

        JarMetadata metadata = reader.read(jar);

        assertNull(metadata.groupId(), "must not report the JAR as jackson-core");
        assertNull(metadata.pomPropertiesEntry());
        assertEquals("İBB Phoenix", metadata.artifactId());
        assertEquals("2.0.0", metadata.version());
    }

    @Test
    void picksThePomPropertiesThatMatchesTheManifestTitle() throws Exception {
        JarMetadata metadata = reader.read(shadedJar("app.jar", "phoenix"));

        assertEquals("tr.ibb", metadata.groupId());
        assertEquals("phoenix", metadata.artifactId());
    }

    @Test
    void picksThePomPropertiesThatMatchesTheJarFileName() throws Exception {
        JarMetadata metadata = reader.read(shadedJar("phoenix-1.0.jar", "İBB Phoenix"));

        assertEquals("tr.ibb", metadata.groupId());
        assertEquals("phoenix", metadata.artifactId());
        assertEquals("1.0", metadata.version());
    }

    @Test
    void keepsManifestAttributesInAlphabeticalOrder() throws Exception {
        JarMetadata metadata = reader.read(shadedJar("app.jar", "phoenix"));

        List<String> keys = new ArrayList<>(metadata.manifestAttributes().keySet());
        List<String> sorted = new ArrayList<>(keys);
        sorted.sort(String::compareTo);
        assertEquals(sorted, keys);
    }

    private Path shadedJar(String fileName, String implementationTitle) throws Exception {
        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.put(Attributes.Name.IMPLEMENTATION_TITLE, implementationTitle);
        main.put(Attributes.Name.IMPLEMENTATION_VERSION, "2.0.0");
        main.putValue("Created-By", "test");
        main.putValue("Build-Jdk-Spec", "21");

        Path jar = temporaryDirectory.resolve(fileName);
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream output = new JarOutputStream(file, manifest)) {
            addPomProperties(output, "com.fasterxml.jackson.core", "jackson-core", "2.13.5");
            addPomProperties(output, "tr.ibb", "phoenix", "1.0");
        }
        return jar;
    }

    private static void addPomProperties(
            JarOutputStream output, String groupId, String artifactId, String version) throws Exception {
        output.putNextEntry(new ZipEntry(
                "META-INF/maven/" + groupId + "/" + artifactId + "/pom.properties"));
        output.write(("groupId=" + groupId + "\nartifactId=" + artifactId + "\nversion=" + version + "\n")
                .getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }
}
