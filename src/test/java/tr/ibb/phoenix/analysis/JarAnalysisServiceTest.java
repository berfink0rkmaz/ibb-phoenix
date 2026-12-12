package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.archive.JarInspector;
import tr.ibb.phoenix.archive.JarMetadataReader;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarAnalysisServiceTest {
    private final JarClassAnalyzer classAnalyzer =
            new JarClassAnalyzer(new ClassFileAnalyzer());
    private final JarAnalysisService analysisService = new JarAnalysisService(
            new JarInspector(),
            classAnalyzer,
            new FrameworkDetector(),
            new JarMetadataReader());

    @Test
    void combinesJarInventoryClassesLibrariesAndMavenMetadataAsJson() throws Exception {
        String json = analysisService.analyzeAsJson(
                Path.of("fixtures/boot/fixture-boot.jar"));
        JsonNode report = new ObjectMapper().readTree(json);

        assertEquals("fixture-boot.jar",
                report.path("jarContents").path("jarName").asText());
        assertTrue(report.path("jarContents").path("classFiles").size() > 0);
        assertTrue(report.path("jarContents").path("metaInfEntries").size() > 0);
        assertTrue(report.path("classes").size() > 0);
        assertEquals("tr.ibb.phoenix.fixture",
                report.path("mavenMetadata").path("groupId").asText());
        assertEquals("fixture-boot",
                report.path("mavenMetadata").path("artifactId").asText());
        assertEquals("1.0.0",
                report.path("mavenMetadata").path("version").asText());

        boolean springDetected = false;
        for (JsonNode library : report.path("detectedLibraries")) {
            if ("Spring".equals(library.path("name").asText())) {
                springDetected = true;
                break;
            }
        }
        assertTrue(springDetected);
    }
}
