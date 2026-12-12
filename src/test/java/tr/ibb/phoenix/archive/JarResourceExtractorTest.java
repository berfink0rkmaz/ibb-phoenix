package tr.ibb.phoenix.archive;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
                Path.of("fixtures/simple/simple.jar"),
                outputDirectory);

        assertTrue(copied.isEmpty());
    }
}
