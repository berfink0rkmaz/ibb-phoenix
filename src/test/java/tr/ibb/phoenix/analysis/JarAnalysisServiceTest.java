package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.archive.JarInspector;
import tr.ibb.phoenix.archive.JarMetadataReader;
import tr.ibb.phoenix.decompile.DecompilationError;
import tr.ibb.phoenix.decompile.DecompilationErrorType;

import java.util.List;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarAnalysisServiceTest {
    private final KnownLibraryCoordinateMapper coordinateMapper = new KnownLibraryCoordinateMapper();
    private final JarClassAnalyzer classAnalyzer =
            new JarClassAnalyzer(new ClassFileAnalyzer());
    private final JarAnalysisService analysisService = new JarAnalysisService(
            new JarInspector(),
            classAnalyzer,
            new FrameworkDetector(),
            new JarMetadataReader(),
            (jarPath, packages) -> new LibraryCatalogResult(
                    coordinateMapper.mapPackages(packages),
                    List.of(new LibraryCatalogEntry(
                            "org.springframework", "spring-context", "5.3.31",
                            List.of("BOOT-INF/lib/spring-context-5.3.31.jar"),
                            List.of("org.springframework.context"),
                            ArtifactPresence.FOUND,
                            List.of("http://artifactory.test/org/springframework/spring-context/5.3.31/spring-context-5.3.31.jar"),
                            null))));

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

        assertEquals(1, report.path("libraryCatalog").size());
        assertTrue(report.path("packageLibraryMatches").size() > 0);
        boolean springPackageMapped = false;
        for (JsonNode match : report.path("packageLibraryMatches")) {
            if ("org.springframework:spring-context".equals(match.path("gav").asText())) {
                springPackageMapped = true;
                break;
            }
        }
        assertTrue(springPackageMapped);
        JsonNode catalogEntry = report.path("libraryCatalog").get(0);
        assertEquals("org.springframework:spring-context:5.3.31", catalogEntry.path("gav").asText());
        assertEquals("FOUND", catalogEntry.path("artifactPresence").asText());
        assertEquals("bulundu", catalogEntry.path("statusLabel").asText());

        boolean springDetected = false;
        for (JsonNode library : report.path("detectedLibraries")) {
            if ("Spring".equals(library.path("name").asText())) {
                springDetected = true;
                break;
            }
        }
        assertTrue(springDetected);
    }

    @Test
    void serializesDecompilationFailuresInTheAnalysisReport() throws Exception {
        JarAnalysisReport report = analysisService.analyze(
                Path.of("fixtures/boot/fixture-boot.jar"));
        JarAnalysisReport reportWithErrors = report.withDecompilationErrors(List.of(
                new DecompilationError(
                        "broken/Broken.class",
                        DecompilationErrorType.CLASS_DECOMPILATION,
                        "Unsupported bytecode")));

        JsonNode json = new ObjectMapper().readTree(analysisService.toJson(reportWithErrors));

        assertEquals(1, json.path("decompilationErrors").size());
        assertEquals("broken/Broken.class",
                json.path("decompilationErrors").get(0).path("entryName").asText());
        assertEquals("CLASS_DECOMPILATION",
                json.path("decompilationErrors").get(0).path("type").asText());
    }
}
