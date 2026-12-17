package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.archive.JarContents;
import tr.ibb.phoenix.archive.JarMetadata;
import tr.ibb.phoenix.decompile.DecompilationError;
import tr.ibb.phoenix.decompile.DecompilationErrorType;
import tr.ibb.phoenix.decompile.DecompilationResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectSummaryReportGeneratorTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void writesClassCountsMissingLibrariesAndManualActions() throws Exception {
        // A and B were decompiled, C was not. B has a compiler error, so javac wrote no .class files.
        Path project = temporaryDirectory.resolve("project");
        Path sources = Files.createDirectories(project.resolve("src/main/java/example"));
        Files.createFile(sources.resolve("A.java"));
        Files.createFile(sources.resolve("B.java"));

        List<ClassFileInfo> classInfos = List.of(
                classInfo("example.A"), classInfo("example.B"), classInfo("example.C"));
        LibraryCatalogEntry missing = new LibraryCatalogEntry(
                "com.example", "missing-lib", "1.2", List.of("lib/missing-lib-1.2.jar"),
                List.of(), ArtifactPresence.NOT_FOUND, List.of("http://repo/missing"), "HTTP 404");
        LibraryCatalogEntry unverified = new LibraryCatalogEntry(
                "com.example", "unknown-lib", "2.0", List.of("lib/unknown-lib-2.0.jar"),
                List.of(), ArtifactPresence.UNKNOWN, List.of(), "Repository check failed");
        JarAnalysisReport analysis = new JarAnalysisReport(
                new JarContents("fixture.jar",
                        List.of("example/A.class", "example/B.class", "example/C.class"),
                        List.of(), List.of()),
                classInfos,
                List.of(),
                new JarMetadata("fixture.jar", null, null, null, null, Map.of()),
                List.of(missing, unverified),
                List.of(),
                List.of(new DecompilationError(
                        "example/C.class", DecompilationErrorType.CLASS_DECOMPILATION,
                        "Unsupported bytecode")));
        DecompilationResult decompilation = DecompilationResult.partialSuccess(
                "CFR", List.of("src/main/java/example/A.java", "src/main/java/example/B.java"),
                analysis.decompilationErrors());
        MavenCompilationError compilerError = new MavenCompilationError(
                "src/main/java/example/B.java", 14, 5, "cannot find symbol");
        MavenBuildResult build = new MavenBuildResult(
                MavenBuildStatus.FAILED, 1, 100, "BUILD FAILURE", List.of(compilerError));
        ProjectSummaryReportGenerator generator = new ProjectSummaryReportGenerator();

        ProjectSummaryReport summary = generator.generate(project, analysis, decompilation, build);
        generator.write(project, summary);

        assertEquals(3, summary.totalClasses());
        assertEquals(1, summary.compiledClasses());
        assertEquals(List.of("example.A"), summary.compiledClassNames());
        assertEquals(List.of("example.B", "example.C"), summary.classesNotCompiled());
        assertEquals(List.of("com.example:missing-lib:1.2"), summary.librariesNotFound());
        assertEquals(List.of("com.example:unknown-lib:2.0"), summary.librariesUnverified());
        assertTrue(summary.manualActions().stream()
                .anyMatch(item -> item.item().contains("example/B.java:14:5")
                        && item.reason().contains("cannot find symbol")));
        assertTrue(summary.manualActions().stream()
                .anyMatch(item -> item.item().equals("example/C.class")
                        && item.reason().equals("Unsupported bytecode")));
        assertTrue(summary.manualActions().stream()
                .anyMatch(item -> item.item().equals("example.C")
                        && item.reason().startsWith("Kaynak dosya üretilemedi")));
        assertTrue(summary.manualActions().stream()
                .noneMatch(item -> item.item().equals("example.A")), "A has no error and needs no review");
        assertTrue(Files.readString(project.resolve("summary-report.md"))
                .contains("3 sınıf bulundu; 1 tanesi derleme hatası vermedi, 2 tanesi elle düzeltilmeli."));
        JsonNode json = new ObjectMapper().readTree(project.resolve("summary-report.json").toFile());
        assertEquals(3, json.path("totalClasses").asInt());
        assertEquals(1, json.path("compiledClasses").asInt());
        assertEquals(1, json.path("librariesNotFound").size());
    }

    private static ClassFileInfo classInfo(String name) {
        return new ClassFileInfo(name, 52, "Java 8", List.of(), List.of());
    }

    @Test
    void countsCompiledClassesAfterSuccessfulBuild() throws Exception {
        Path project = temporaryDirectory.resolve("success");
        Path sources = Files.createDirectories(project.resolve("src/main/java/example"));
        Files.createFile(sources.resolve("A.java"));
        Path classes = Files.createDirectories(project.resolve("target/classes/example"));
        Files.createFile(classes.resolve("A.class"));
        Files.createFile(classes.resolve("A$1.class"));

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                project, analysis("example.A", "example.A$1"),
                DecompilationResult.success("CFR", List.of("src/main/java/example/A.java")),
                new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 10, "BUILD SUCCESS"));

        assertEquals(2, summary.compiledClasses());
        assertEquals("2 sınıf bulundu; 2 tanesi derlendi.", summary.compilationSummary());
    }

    @Test
    void doesNotCountAnyClassWhenTheBuildDidNotRun() throws Exception {
        Path project = temporaryDirectory.resolve("timeout");
        Path sources = Files.createDirectories(project.resolve("src/main/java/example"));
        Files.createFile(sources.resolve("A.java"));

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                project, analysis("example.A"),
                DecompilationResult.success("CFR", List.of("src/main/java/example/A.java")),
                new MavenBuildResult(MavenBuildStatus.TIMED_OUT, null, 180_000, ""));

        assertEquals(0, summary.compiledClasses());
        assertEquals("1 sınıf bulundu; derleme tamamlanamadığı için (TIMED_OUT) hiçbir sınıf doğrulanamadı.",
                summary.compilationSummary());
        assertTrue(summary.manualActions().stream()
                .anyMatch(item -> item.item().equals("Maven derlemesi")));
    }

    private static JarAnalysisReport analysis(String... classNames) {
        List<ClassFileInfo> infos = java.util.Arrays.stream(classNames).map(name -> classInfo(name)).toList();
        List<String> entries = java.util.Arrays.stream(classNames)
                .map(name -> name.replace('.', '/') + ".class").toList();
        return new JarAnalysisReport(
                new JarContents("fixture.jar", entries, List.of(), List.of()),
                infos, List.of(),
                new JarMetadata("fixture.jar", null, null, null, null, Map.of()),
                List.of(), List.of(), List.of());
    }
}
