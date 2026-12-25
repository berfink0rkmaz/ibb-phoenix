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
import static org.junit.jupiter.api.Assertions.assertFalse;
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
                        List.of(), List.of(), List.of(), List.of()),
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
                .contains("3 sınıf bulundu: 1 sınıfta derleme hatası yok, 2 sınıf elle düzeltilmeli."
                        + " Ayrıca 2 kütüphane elle incelenmeli."));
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

        // A$1 is part of A.java, so only A is counted.
        assertEquals(1, summary.compiledClasses());
        assertEquals("1 sınıf bulundu; 1 tanesi derlendi.", summary.compilationSummary());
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

    @Test
    void doesNotCallClassesErrorFreeWhenAnErrorPathCannotBeMatched() throws Exception {
        Path project = temporaryDirectory.resolve("unmatched");
        Path sources = Files.createDirectories(project.resolve("src/main/java/example"));
        Files.createFile(sources.resolve("A.java"));
        // An absolute path means the error could not be placed inside the project.
        String outsidePath = temporaryDirectory.resolve("elsewhere/src/main/java/example/A.java")
                .toAbsolutePath().toString();
        MavenCompilationError outside = new MavenCompilationError(outsidePath, 3, 1, "cannot find symbol");

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                project, analysis("example.A"),
                DecompilationResult.success("CFR", List.of("src/main/java/example/A.java")),
                new MavenBuildResult(MavenBuildStatus.FAILED, 1, 10, "BUILD FAILURE", List.of(outside)));

        assertEquals(0, summary.compiledClasses());
        assertEquals("1 sınıf bulundu; derleme tamamlanamadığı için (FAILED) hiçbir sınıf doğrulanamadı.",
                summary.compilationSummary());
        assertTrue(summary.manualActions().stream()
                .anyMatch(item -> item.item().startsWith(outsidePath + ":3")),
                "the unmatched error must still be listed for manual review");
    }

    @Test
    void keepsLocatedErrorsWhenAnotherErrorIsInsideTheProjectButOutsideTheSources() throws Exception {
        Path project = temporaryDirectory.resolve("generated");
        Path sources = Files.createDirectories(project.resolve("src/main/java/example"));
        Files.createFile(sources.resolve("A.java"));
        Files.createFile(sources.resolve("B.java"));
        List<MavenCompilationError> errors = List.of(
                new MavenCompilationError("src/main/java/example/B.java", 5, 9, "incompatible types"),
                new MavenCompilationError("target/generated-sources/example/Gen.java", 1, 1, "error"));

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                project, analysis("example.A", "example.B"),
                DecompilationResult.success("CFR", List.of()),
                new MavenBuildResult(MavenBuildStatus.FAILED, 1, 10, "BUILD FAILURE", errors));

        assertEquals(List.of("example.A"), summary.compiledClassNames());
        assertEquals("2 sınıf bulundu: 1 sınıfta derleme hatası yok, 1 sınıf elle düzeltilmeli.",
                summary.compilationSummary());
    }

    @Test
    void explainsWhetherAnUnverifiedLibraryWasLookedUp() throws Exception {
        LibraryCatalogEntry noCoordinate = new LibraryCatalogEntry(
                null, null, "9.0.83", List.of("BOOT-INF/lib/tomcat-embed-core-9.0.83.jar"),
                List.of("org.apache.catalina"), ArtifactPresence.UNKNOWN, List.of(), "Maven koordinatı çözülemedi");
        LibraryCatalogEntry noVersion = new LibraryCatalogEntry(
                "org.slf4j", "slf4j-api", null, List.of(),
                List.of("org.slf4j"), ArtifactPresence.UNKNOWN, List.of(), null);
        LibraryCatalogEntry noAnswer = new LibraryCatalogEntry(
                "com.example", "private-lib", "1.0", List.of("BOOT-INF/lib/private-lib-1.0.jar"),
                List.of(), ArtifactPresence.UNKNOWN, List.of("http://repo/private-lib-1.0.jar"),
                "Artifactory HTTP status 401");
        JarAnalysisReport analysis = new JarAnalysisReport(
                new JarContents("fixture.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(), List.of(),
                new JarMetadata("fixture.jar", null, null, null, null, Map.of()),
                List.of(noCoordinate, noVersion, noAnswer), List.of(), List.of());

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                temporaryDirectory, analysis, DecompilationResult.success("CFR", List.of()),
                new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 10, "BUILD SUCCESS"));

        Map<String, String> reasons = summary.manualActions().stream()
                .collect(java.util.stream.Collectors.toMap(ManualReviewItem::item, ManualReviewItem::reason));
        assertTrue(reasons.get("BOOT-INF/lib/tomcat-embed-core-9.0.83.jar")
                .startsWith("Maven koordinatı bulunamadı; depoda aranamadı."));
        assertTrue(reasons.get("org.slf4j:slf4j-api").startsWith("Sürümü bilinmediği için depoda aranamadı"));
        assertEquals("Depodan net cevap alınamadı (Artifactory HTTP status 401); depo erişimini kontrol edin."
                        + " JAR lib/ klasörüne kopyalandı ve pom.xml'e system kapsamıyla eklendi.",
                reasons.get("com.example:private-lib:1.0"));
        assertTrue(reasons.get("BOOT-INF/lib/tomcat-embed-core-9.0.83.jar").endsWith("JAR lib/ klasörüne kopyalandı"
                + " ve pom.xml'e system kapsamıyla eklendi."));
        assertFalse(reasons.get("org.slf4j:slf4j-api").contains("lib/"),
                "a library known only from its packages has no JAR file to copy");
    }

    @Test
    void countsAnUnreadableClassAndListsItForManualReview() throws Exception {
        Path project = temporaryDirectory.resolve("unreadable");
        Files.createDirectories(project.resolve("src/main/java/example"));
        Files.createFile(project.resolve("src/main/java/example/A.java"));
        JarAnalysisReport analysis = new JarAnalysisReport(
                new JarContents("fixture.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(classInfo("example.A")), List.of(),
                new JarMetadata("fixture.jar", null, null, null, null, Map.of()),
                List.of(), List.of(), List.of(),
                List.of(new UnreadableClass("example.Broken", "example/Broken.class", "ArrayIndexOutOfBoundsException")));

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                project, analysis, DecompilationResult.success("CFR", List.of("src/main/java/example/A.java")),
                new MavenBuildResult(MavenBuildStatus.FAILED, 1, 10, "BUILD FAILURE",
                        List.of(new MavenCompilationError("src/main/java/example/A.java", 1, 1, "error"))));

        // Skipping the broken class during analysis must not shrink the total.
        assertEquals(2, summary.totalClasses());
        assertTrue(summary.classesNotCompiled().contains("example.Broken"));
        assertTrue(summary.manualActions().stream().anyMatch(item -> item.item().equals("example/Broken.class")
                && item.reason().startsWith("Sınıf dosyası okunamadı")));
    }

    @Test
    void notesWhenAnOldJarIsBuiltForJava8() throws Exception {
        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                temporaryDirectory, analysisOfVersion(50, "Java 6"),
                DecompilationResult.success("CFR", List.of()),
                new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 10, "BUILD SUCCESS"));

        assertTrue(summary.manualActions().stream().anyMatch(item -> item.item().equals("pom.xml")
                && item.reason().startsWith("JAR Java 6 hedefiyle derlenmiş")));
    }

    @Test
    void saysTheOriginalPomWasUsedAndListsItsNotes() throws Exception {
        ProjectDescriptor descriptor = new ProjectDescriptor(temporaryDirectory.resolve("pom.xml"), 11, List.of(),
                List.of(), ProjectDescriptor.PomSource.ORIGINAL, "META-INF/maven/g/a/pom.xml",
                List.of(new ManualReviewItem("pom.xml", "Orijinal pom Java 11 belirtiyor")));

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                temporaryDirectory, analysisOfVersion(50, "Java 6"),
                DecompilationResult.success("CFR", List.of()),
                new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 10, "BUILD SUCCESS"), descriptor);

        assertTrue(summary.toMarkdown().contains("- pom.xml kaynağı: JAR'daki orijinal pom.xml (META-INF/maven/g/a/pom.xml)"));
        assertTrue(summary.manualActions().contains(new ManualReviewItem("pom.xml", "Orijinal pom Java 11 belirtiyor")));
        // The original pom keeps its own Java level, so the "built as Java 8" note does not apply.
        assertFalse(summary.manualActions().stream().anyMatch(item -> item.reason().startsWith("JAR Java 6")));
    }

    @Test
    void saysWhenTheOriginalPomWasKeptWithoutTheCheckAndNothingWentToLib() throws Exception {
        ProjectDescriptor descriptor = new ProjectDescriptor(temporaryDirectory.resolve("pom.xml"), 21, List.of(),
                List.of(), ProjectDescriptor.PomSource.ORIGINAL_UNCHECKED, "META-INF/maven/g/a/pom.xml", List.of());
        LibraryCatalogEntry unknown = new LibraryCatalogEntry(null, "spring-jcl", "6.2.19",
                List.of("BOOT-INF/lib/spring-jcl-6.2.19.jar"), List.of(), ArtifactPresence.UNKNOWN, List.of(), null);
        JarAnalysisReport analysis = new JarAnalysisReport(
                new JarContents("app.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(), List.of(), new JarMetadata("app.jar", null, null, null, null, Map.of()), List.of(unknown));

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                temporaryDirectory, analysis, DecompilationResult.success("CFR", List.of()),
                new MavenBuildResult(MavenBuildStatus.FAILED, 1, 10, "BUILD FAILURE"), descriptor);

        assertTrue(summary.toMarkdown().contains("eksik bağımlılık kontrolü yapılamadı"));
        assertTrue(summary.manualActions().stream().anyMatch(item -> item.reason().endsWith(
                "JAR lib/'e kopyalanmadı; pom.xml orijinal pom olarak bırakıldı.")));
    }

    @Test
    void doesNotNoteTheJavaVersionForJava8OrNewer() throws Exception {
        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                temporaryDirectory, analysisOfVersion(52, "Java 8"),
                DecompilationResult.success("CFR", List.of()),
                new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 10, "BUILD SUCCESS"));

        assertTrue(summary.manualActions().stream().noneMatch(item -> item.item().equals("pom.xml")));
    }

    @Test
    void listsVersionsCompletedOutsideTheLibraryJarWithTheirSource() throws Exception {
        LibraryCatalogEntry fromBom = new LibraryCatalogEntry(
                "org.slf4j", "slf4j-api", "1.7.36", List.of(), List.of("org.slf4j"), ArtifactPresence.FOUND,
                List.of("http://repo/slf4j-api-1.7.36.jar"), null,
                "uygulamanın parent pom'u org.springframework.boot:spring-boot-starter-parent:2.7.18");
        LibraryCatalogEntry fromNestedJar = new LibraryCatalogEntry(
                "org.springframework", "spring-core", "5.3.31", List.of("BOOT-INF/lib/spring-core-5.3.31.jar"),
                List.of(), ArtifactPresence.FOUND, List.of("http://repo/spring-core-5.3.31.jar"), null,
                LibraryVersionResolver.SOURCE_NESTED_JAR);
        JarAnalysisReport analysis = new JarAnalysisReport(
                new JarContents("fixture.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(), List.of(), new JarMetadata("fixture.jar", null, null, null, null, Map.of()),
                List.of(fromBom, fromNestedJar), List.of(), List.of());

        ProjectSummaryReport summary = new ProjectSummaryReportGenerator().generate(
                temporaryDirectory, analysis, DecompilationResult.success("CFR", List.of()),
                new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 10, "BUILD SUCCESS"));

        assertEquals(List.of("org.slf4j:slf4j-api:1.7.36 (kaynak: uygulamanın parent pom'u"
                        + " org.springframework.boot:spring-boot-starter-parent:2.7.18)"),
                summary.librariesWithCompletedVersion());
        assertTrue(summary.toMarkdown().contains("## Sürümü pom.xml, Class-Path veya BOM'dan tamamlanan kütüphaneler"));
    }

    private static JarAnalysisReport analysisOfVersion(int majorVersion, String javaVersion) {
        return new JarAnalysisReport(
                new JarContents("old.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(new ClassFileInfo("example.Old", majorVersion, javaVersion, List.of(), List.of())),
                List.of(), new JarMetadata("old.jar", null, null, null, null, Map.of()),
                List.of(), List.of(), List.of());
    }

    private static JarAnalysisReport analysis(String... classNames) {
        List<ClassFileInfo> infos = java.util.Arrays.stream(classNames).map(name -> classInfo(name)).toList();
        List<String> entries = java.util.Arrays.stream(classNames)
                .map(name -> name.replace('.', '/') + ".class").toList();
        return new JarAnalysisReport(
                new JarContents("fixture.jar", entries, List.of(), List.of(), List.of(), List.of()),
                infos, List.of(),
                new JarMetadata("fixture.jar", null, null, null, null, Map.of()),
                List.of(), List.of(), List.of());
    }
}
