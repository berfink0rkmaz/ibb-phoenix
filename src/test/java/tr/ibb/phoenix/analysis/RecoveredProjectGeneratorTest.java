package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.archive.JarInspector;
import tr.ibb.phoenix.archive.JarMetadataReader;
import tr.ibb.phoenix.archive.JarResourceExtractor;
import tr.ibb.phoenix.archive.NestedJarLibraryScanner;
import tr.ibb.phoenix.decompile.CfrDecompiler;
import tr.ibb.phoenix.decompile.DecompilationError;
import tr.ibb.phoenix.decompile.DecompilationErrorType;
import tr.ibb.phoenix.decompile.DecompilationResult;
import tr.ibb.phoenix.decompile.Decompiler;
import tr.ibb.phoenix.decompile.DecompilerSelector;
import tr.ibb.phoenix.decompile.VineflowerDecompiler;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecoveredProjectGeneratorTest {
    @Test
    void writesUntranslatedClassErrorsIntoGeneratedJsonReport() throws Exception {
        Path output = Path.of("target/test-output/project-with-decompile-error").toAbsolutePath();
        deleteIfPresent(output);

        NestedJarLibraryScanner scanner = new NestedJarLibraryScanner();
        KnownLibraryCoordinateMapper mapper = new KnownLibraryCoordinateMapper();
        MavenArtifactRepositoryVerifier verifier = new MavenArtifactRepositoryVerifier(
                URI.create("http://artifactory.test/repo/"), mapper, scanner,
                request -> { throw new IOException("No requests are expected for the simple fixture"); });
        JarAnalysisService analysis = new JarAnalysisService(
                new JarInspector(),
                new JarClassAnalyzer(new ClassFileAnalyzer()),
                new FrameworkDetector(),
                new JarMetadataReader(),
                new LibraryCatalogService(scanner, verifier, new LibraryListMerger(mapper), mapper));
        Decompiler failingDecompiler = new Decompiler() {
            @Override
            public String getName() {
                return "TestDecompiler";
            }

            @Override
            public DecompilationResult decompile(Path inputJar, Path outputDirectory) {
                return DecompilationResult.partialSuccess(
                        getName(),
                        List.of("src/main/java/example/Translated.java"),
                        List.of(new DecompilationError(
                                "broken/Broken.class",
                                DecompilationErrorType.CLASS_DECOMPILATION,
                                "Unsupported bytecode")));
            }
        };
        RecoveredProjectGenerator generator = new RecoveredProjectGenerator(
                analysis,
                new DecompilerSelector(List.of(failingDecompiler), "TestDecompiler"),
                new JarResourceExtractor(),
                new MavenProjectDescriptorGenerator(new MavenPomGenerator(), new MissingLibraryExtractor()),
                new MavenSettingsWriter(URI.create("http://sdlc2:8282/artifactory/repo"), ""),
                projectRoot -> new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 1, "BUILD SUCCESS"),
                new ProjectSummaryReportGenerator());

        generator.generate(Path.of("fixtures/boot/fixture-simple.jar"), output);

        JsonNode report = new ObjectMapper().readTree(Files.readString(output.resolve("analysis-report.json")));
        assertEquals("broken/Broken.class",
                report.path("decompilationErrors").get(0).path("entryName").asText());
        assertEquals("Unsupported bytecode",
                report.path("decompilationErrors").get(0).path("message").asText());
    }

    @Test
    void createsIntellijFriendlyMavenProjectWithLocalArtifactorySettings() throws Exception {
        Path output = Path.of("target/test-output/full-project").toAbsolutePath();
        deleteIfPresent(output);

        NestedJarLibraryScanner scanner = new NestedJarLibraryScanner();
        KnownLibraryCoordinateMapper mapper = new KnownLibraryCoordinateMapper();
        MavenArtifactRepositoryVerifier verifier = new MavenArtifactRepositoryVerifier(
                URI.create("http://artifactory.test/repo/"), mapper, scanner,
                request -> { throw new IOException("No requests are expected for the simple fixture"); });
        JarAnalysisService analysis = new JarAnalysisService(
                new JarInspector(),
                new JarClassAnalyzer(new ClassFileAnalyzer()),
                new FrameworkDetector(),
                new JarMetadataReader(),
                new LibraryCatalogService(scanner, verifier, new LibraryListMerger(mapper), mapper));
        RecoveredProjectGenerator generator = new RecoveredProjectGenerator(
                analysis,
                new DecompilerSelector(
                        List.of(new CfrDecompiler(), new VineflowerDecompiler()), "CFR"),
                new JarResourceExtractor(),
                new MavenProjectDescriptorGenerator(new MavenPomGenerator(), new MissingLibraryExtractor()),
                new MavenSettingsWriter(URI.create("http://sdlc2:8282/artifactory/repo"), ""),
                projectRoot -> new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 1, "BUILD SUCCESS"),
                new ProjectSummaryReportGenerator());

        RecoveredProjectResult result = generator.generate(
                Path.of("fixtures/boot/fixture-simple.jar"), output);

        assertEquals(output, result.projectDirectory());
        assertEquals(8, result.descriptor().javaRelease());
        assertTrue(result.buildResult().successful());
        assertTrue(Files.isRegularFile(output.resolve("pom.xml")));
        assertTrue(Files.isDirectory(output.resolve("src/main/java")));
        assertTrue(Files.isDirectory(output.resolve("src/main/resources")));
        assertTrue(Files.isDirectory(output.resolve("lib")));
        assertTrue(Files.isRegularFile(output.resolve(".gitignore")));
        assertTrue(Files.isRegularFile(output.resolve("README.md")));
        assertTrue(Files.isRegularFile(output.resolve("analysis-report.json")));
        assertTrue(Files.isRegularFile(output.resolve("summary-report.json")));
        assertTrue(Files.isRegularFile(output.resolve("summary-report.md")));
        assertTrue(Files.isRegularFile(output.resolve("settings.xml")));
        assertTrue(Files.isRegularFile(output.resolve(".mvn/maven.config")));
        try (Stream<Path> javaSources = Files.list(output.resolve("src/main/java"))) {
            assertTrue(javaSources.anyMatch(Files::isDirectory));
        }
        assertTrue(Files.readString(output.resolve("settings.xml"))
                .contains("http://sdlc2:8282/artifactory/repo"));
        assertTrue(Files.readString(output.resolve(".mvn/maven.config"))
                .contains("settings.xml"));
        assertTrue(Files.readString(output.resolve("analysis-report.json"))
                .contains("\"decompilationErrors\""));
        assertThrows(IOException.class, () -> generator.generate(
                Path.of("fixtures/boot/fixture-simple.jar"), output));
    }

    private static void deleteIfPresent(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
