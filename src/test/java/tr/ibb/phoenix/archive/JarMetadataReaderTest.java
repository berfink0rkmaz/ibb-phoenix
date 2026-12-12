package tr.ibb.phoenix.archive;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}
