package tr.ibb.phoenix.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import tr.ibb.phoenix.analysis.ClassFileAnalyzer;
import tr.ibb.phoenix.analysis.FrameworkDetector;
import tr.ibb.phoenix.analysis.JarAnalysisService;
import tr.ibb.phoenix.analysis.JarClassAnalyzer;
import tr.ibb.phoenix.analysis.KnownLibraryCoordinateMapper;
import tr.ibb.phoenix.analysis.LibraryCatalogResult;
import tr.ibb.phoenix.analysis.MavenBuildResult;
import tr.ibb.phoenix.analysis.MavenBuildStatus;
import tr.ibb.phoenix.analysis.MavenPomGenerator;
import tr.ibb.phoenix.analysis.MavenProjectDescriptorGenerator;
import tr.ibb.phoenix.analysis.MavenSettingsWriter;
import tr.ibb.phoenix.analysis.MissingLibraryExtractor;
import tr.ibb.phoenix.analysis.ProjectBuildRunner;
import tr.ibb.phoenix.analysis.ProjectSummaryReportGenerator;
import tr.ibb.phoenix.analysis.RecoveredProjectGenerator;
import tr.ibb.phoenix.archive.JarInspector;
import tr.ibb.phoenix.archive.JarMetadataReader;
import tr.ibb.phoenix.archive.JarResourceExtractor;
import tr.ibb.phoenix.decompile.CfrDecompiler;
import tr.ibb.phoenix.decompile.DecompilerSelector;
import tr.ibb.phoenix.decompile.VineflowerDecompiler;
import tr.ibb.phoenix.web.WebJobViews.JobView;
import tr.ibb.phoenix.web.WebJobViews.StageView;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebJobServiceTest {
    private static final Path SIMPLE_JAR = Path.of("fixtures/boot/fixture-simple.jar");

    @TempDir
    Path temporaryDirectory;

    @Test
    void fullRecoveryRunsAllStagesAndStreamsMavenLines() throws Exception {
        WebJobStore store = store();
        WebJobService service = service(store);

        WebJob job = service.start(upload("legacy.jar", Files.readAllBytes(SIMPLE_JAR)), WebJobProfile.FULL, "vineflower");

        JobView view = job.view(true);
        assertEquals(WebJob.Status.SUCCEEDED, view.status(), String.join("\n", view.logs()));
        assertEquals("Vineflower", view.decompiler());
        assertEquals(64, view.sha256().length());
        assertEquals(List.of("ARCHIVE", "ANALYSIS", "DECOMPILE", "PROJECT", "BUILD", "REPORT"),
                view.stages().stream().map(StageView::key).toList());
        assertTrue(view.stages().stream().allMatch(stage -> stage.status() == WebJob.StageStatus.DONE));
        assertEquals("Standart JAR", view.archive().archiveType());
        assertEquals(0, view.archive().loaderClasses());
        assertTrue(view.archive().applicationClasses() > 0);

        // Maven's lines arrive in order, between the command line and the build summary.
        List<String> logs = view.logs();
        int command = logs.indexOf("$ mvn -B clean compile");
        int first = logs.indexOf("[INFO] Scanning for projects...");
        int last = logs.indexOf("[INFO] BUILD SUCCESS");
        assertTrue(command >= 0 && command < first && first < last, String.join("\n", logs));

        assertEquals("SUCCESS", view.result().buildStatus());
        assertTrue(Files.isRegularFile(job.workDirectory().resolve("output/legacy/pom.xml")));
        assertEquals(List.of(job), store.recent());
    }

    @Test
    void quickScanOnlyAnalyzesAndSkipsTheRest() throws Exception {
        WebJobService service = service(store());

        WebJob job = service.start(upload("legacy.jar", Files.readAllBytes(SIMPLE_JAR)), WebJobProfile.QUICK, "cfr");

        JobView view = job.view(true);
        assertEquals(WebJob.Status.SUCCEEDED, view.status());
        assertEquals(WebJob.StageStatus.DONE, view.stages().get(0).status());
        assertEquals(WebJob.StageStatus.DONE, view.stages().get(1).status());
        assertTrue(view.stages().subList(2, 6).stream()
                .allMatch(stage -> stage.status() == WebJob.StageStatus.SKIPPED));
        assertNull(view.result());
        assertTrue(Files.isRegularFile(job.workDirectory().resolve("output/legacy/analysis-report.json")));
        assertFalse(Files.exists(job.workDirectory().resolve("output/legacy/pom.xml")));
    }

    @Test
    void rejectsFileThatIsNotAJarAndRemovesItsFolder() throws Exception {
        WebJobStore store = store();
        WebJobService service = service(store);

        InvalidJobRequestException error = assertThrows(InvalidJobRequestException.class,
                () -> service.start(upload("notes.jar", "hello".getBytes()), WebJobProfile.FULL, "cfr"));

        assertEquals("Yüklenen dosya geçerli bir JAR değil", error.getMessage());
        assertTrue(store.recent().isEmpty());
        try (Stream<Path> folders = Files.list(temporaryDirectory.resolve("jobs"))) {
            assertEquals(0, folders.count());
        }
    }

    @Test
    void rejectsUnknownDecompilerAndEmptyUpload() throws Exception {
        WebJobService service = service(store());

        assertThrows(InvalidJobRequestException.class,
                () -> service.start(upload("a.jar", Files.readAllBytes(SIMPLE_JAR)), WebJobProfile.FULL, "procyon"));
        assertThrows(InvalidJobRequestException.class,
                () -> service.start(upload("a.jar", new byte[0]), WebJobProfile.FULL, "cfr"));
    }

    @Test
    void failedStageIsMarkedAndJobEndsWithError() throws Exception {
        WebJobService service = service(store(), projectRoot -> {
            throw new java.io.IOException("Maven çalıştırılamadı");
        });

        WebJob job = service.start(upload("legacy.jar", Files.readAllBytes(SIMPLE_JAR)), WebJobProfile.FULL, "cfr");

        JobView view = job.view(true);
        assertEquals(WebJob.Status.FAILED, view.status());
        assertEquals("Maven çalıştırılamadı", view.errorMessage());
        assertEquals(WebJob.StageStatus.FAILED, view.stages().get(4).status());
        assertEquals(WebJob.StageStatus.PENDING, view.stages().get(5).status());
        assertTrue(view.logs().contains("[phoenix] HATA: Maven çalıştırılamadı"));
    }

    @Test
    void mavenCompileErrorsMarkOnlyTheBuildStage() throws Exception {
        WebJobService service = service(store(), projectRoot ->
                new MavenBuildResult(MavenBuildStatus.FAILED, 1, 5, "[ERROR] COMPILATION ERROR"));

        WebJob job = service.start(upload("legacy.jar", Files.readAllBytes(SIMPLE_JAR)), WebJobProfile.FULL, "cfr");

        JobView view = job.view(true);
        assertEquals(WebJob.Status.SUCCEEDED, view.status(), "the project and its report were still produced");
        assertEquals(WebJob.StageStatus.FAILED, view.stages().get(4).status());
        assertEquals(WebJob.StageStatus.DONE, view.stages().get(5).status());
        assertEquals("FAILED", view.result().buildStatus());
    }

    /** PDF acceptance: for all three test JARs the cards show exactly the summary report's numbers. */
    @ParameterizedTest
    @ValueSource(strings = {"fixtures/boot/fixture-simple.jar", "fixtures/boot/fixture-boot.jar",
            "fixtures/boot/fixture-obfuscated.jar"})
    void scorecardMatchesTheSummaryReport(String fixture) throws Exception {
        Path jar = Path.of(fixture);
        WebJob job = service(store()).start(upload(jar.getFileName().toString(), Files.readAllBytes(jar)),
                WebJobProfile.FULL, "cfr");

        assertEquals(WebJob.Status.SUCCEEDED, job.status(), String.join("\n", job.view(true).logs()));
        Scorecard card = job.scorecard();
        JsonNode report = new ObjectMapper().readTree(job.projectDirectory().resolve("summary-report.json").toFile());
        assertEquals(report.get("compiledClasses").asInt(), card.compiledClasses());
        assertEquals(report.get("totalClasses").asInt(), card.totalClasses());
        assertEquals(report.get("buildStatus").asText(), card.buildStatus());
        assertEquals(report.get("compilationSummary").asText(), card.compilationSummary());
        assertEquals(report.get("librariesNotFound").size(), card.librariesNotFound());
        assertEquals(report.get("librariesUnverified").size(), card.librariesUnverified());
        assertEquals(report.get("librariesWithCompletedVersion").size(), card.librariesVersionCompleted());
        assertEquals(report.get("manualActions").size(), card.manualActions());
        String markdown = Files.readString(job.projectDirectory().resolve("summary-report.md"));
        assertTrue(markdown.contains("JAR'daki sınıf sayısı: " + card.totalClasses()));
        assertTrue(markdown.contains("Derleme hatası olmayan sınıf sayısı: " + card.compiledClasses()));
    }

    @Test
    void keepsOnlySafeJarFileNames() {
        assertEquals("app.jar", WebJobService.safeFileName("../../app.jar"));
        assertEquals("my_app.jar", WebJobService.safeFileName("my app.jar"));
        assertEquals("upload.jar", WebJobService.safeFileName("notes.txt"));
        assertEquals("upload.jar", WebJobService.safeFileName(null));
    }

    private WebJobStore store() throws Exception {
        return new WebJobStore(temporaryDirectory.resolve("jobs"), Duration.ofHours(1), Clock.systemUTC(), false);
    }

    private WebJobService service(WebJobStore store) {
        // A fake Maven that prints a few lines while it "runs".
        ProjectBuildRunner fakeMaven = new ProjectBuildRunner() {
            @Override
            public MavenBuildResult cleanCompile(Path projectDirectory) {
                return cleanCompile(projectDirectory, line -> { });
            }

            @Override
            public MavenBuildResult cleanCompile(Path projectDirectory, Consumer<String> outputLines) {
                List<String> lines = List.of("[INFO] Scanning for projects...",
                        "Downloading from ibb-phoenix-artifactory: http://sdlc2:8282/x.pom",
                        "[INFO] BUILD SUCCESS");
                lines.forEach(outputLines);
                return new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 5, String.join("\n", lines));
            }
        };
        return service(store, fakeMaven);
    }

    private WebJobService service(WebJobStore store, ProjectBuildRunner buildRunner) {
        // The catalog provider is replaced so the test never calls Artifactory over the network.
        JarAnalysisService analysis = new JarAnalysisService(
                new JarInspector(),
                new JarClassAnalyzer(new ClassFileAnalyzer()),
                new FrameworkDetector(),
                new JarMetadataReader(),
                (jarPath, packages) -> new LibraryCatalogResult(List.of(), List.of()));
        DecompilerSelector selector = new DecompilerSelector(
                List.of(new CfrDecompiler(), new VineflowerDecompiler()), "cfr");
        RecoveredProjectGenerator generator = new RecoveredProjectGenerator(
                analysis,
                selector,
                new JarResourceExtractor(),
                new MavenProjectDescriptorGenerator(new MavenPomGenerator(), new MissingLibraryExtractor()),
                new MavenSettingsWriter(URI.create("http://sdlc2:8282/artifactory/repo"), ""),
                buildRunner,
                new ProjectSummaryReportGenerator());
        // Runnable::run runs the job right away on the test thread, so the test needs no waiting.
        return new WebJobService(store, new JarInspector(), analysis, generator, selector, Runnable::run);
    }

    private static MockMultipartFile upload(String name, byte[] content) {
        return new MockMultipartFile("file", name, "application/java-archive", content);
    }
}
