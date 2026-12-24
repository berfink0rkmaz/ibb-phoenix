package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import tr.ibb.phoenix.analysis.ClassFileAnalyzer;
import tr.ibb.phoenix.analysis.FrameworkDetector;
import tr.ibb.phoenix.analysis.JarAnalysisService;
import tr.ibb.phoenix.analysis.JarClassAnalyzer;
import tr.ibb.phoenix.analysis.LibraryCatalogResult;
import tr.ibb.phoenix.analysis.MavenBuildResult;
import tr.ibb.phoenix.analysis.MavenBuildStatus;
import tr.ibb.phoenix.analysis.MavenCompilationError;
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
import tr.ibb.phoenix.decompile.DecompilationError;
import tr.ibb.phoenix.decompile.DecompilationErrorType;
import tr.ibb.phoenix.decompile.DecompilationResult;
import tr.ibb.phoenix.decompile.DecompilerSelector;
import tr.ibb.phoenix.decompile.VineflowerDecompiler;
import tr.ibb.phoenix.web.DecompilerDiffService.ClassDiff;
import tr.ibb.phoenix.web.DecompilerDiffService.ClassEntry;
import tr.ibb.phoenix.web.DecompilerDiffService.Overview;
import tr.ibb.phoenix.web.DecompilerDiffService.State;
import tr.ibb.phoenix.web.DecompilerDiffService.SwapResult;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecompilerDiffServiceTest {
    private static final Path SIMPLE_JAR = Path.of("fixtures/boot/fixture-simple.jar");
    private static final String PERSON = "src/main/java/tr/ibb/phoenix/fixture/simple/Person.java";
    private static final String GREETING = "src/main/java/tr/ibb/phoenix/fixture/simple/Greeting.java";

    @TempDir
    Path temporaryDirectory;

    /** Files the fake Maven reports a javac error for, as long as they hold CFR's code. */
    private final Set<String> brokenWithCfr = new CopyOnWriteArraySet<>();
    private final AtomicInteger builds = new AtomicInteger();

    private final ProjectBuildRunner fakeMaven = projectDirectory -> {
        builds.incrementAndGet();
        List<MavenCompilationError> errors = new ArrayList<>();
        for (String file : brokenWithCfr) {
            String source = Files.readString(projectDirectory.resolve(file));
            if (source.contains("Decompiled with CFR")) {
                errors.add(new MavenCompilationError(file, 3, 1, "cannot find symbol"));
            }
        }
        if (!errors.isEmpty()) {
            return new MavenBuildResult(MavenBuildStatus.FAILED, 1, 5, "[ERROR] COMPILATION ERROR", errors);
        }
        // A successful build is judged by its .class files, so the fake writes one per source.
        Path sources = projectDirectory.resolve("src/main/java");
        try (java.util.stream.Stream<Path> walk = Files.walk(sources)) {
            for (Path source : walk.filter(path -> path.toString().endsWith(".java")).toList()) {
                String relative = sources.relativize(source).toString().replaceFirst("\\.java$", ".class");
                Path classFile = projectDirectory.resolve("target/classes").resolve(relative);
                Files.createDirectories(classFile.getParent());
                Files.write(classFile, new byte[0]);
            }
        }
        return new MavenBuildResult(MavenBuildStatus.SUCCESS, 0, 5, "[INFO] BUILD SUCCESS");
    };

    @Test
    void comparesWithTheOtherEngineAndListsClassesToReviewFirst() throws Exception {
        brokenWithCfr.add(PERSON);
        DecompilerDiffService diff = diffService();
        WebJob job = finishedCfrJob();

        Overview overview = waitUntilReady(diff, job);

        assertEquals("CFR", overview.primaryEngine());
        assertEquals("Vineflower", overview.alternativeEngine());
        assertEquals(6, overview.classes().size());
        ClassEntry first = overview.classes().getFirst();
        assertEquals(PERSON, first.path());
        assertTrue(first.review());
        assertEquals(List.of("1 derleme hatası"), first.reasons());
        assertTrue(overview.classes().stream().skip(1).noneMatch(ClassEntry::review));
        assertTrue(Files.isRegularFile(job.workDirectory().resolve("compare/vineflower").resolve(GREETING)));

        ClassDiff greeting = diff.diff(job, GREETING);
        assertTrue(greeting.primarySource().contains("Decompiled with CFR"));
        assertFalse(greeting.alternativeSource().contains("Decompiled with CFR"));
        assertEquals("CFR", greeting.currentEngine());
    }

    @Test
    void swapsOneClassRebuildsAndCanSwitchBack() throws Exception {
        brokenWithCfr.add(PERSON);
        DecompilerDiffService diff = diffService();
        WebJob job = finishedCfrJob();
        waitUntilReady(diff, job);
        int buildsBefore = builds.get();
        Path projectFile = job.projectDirectory().resolve(PERSON);
        String cfrCode = Files.readString(projectFile);

        SwapResult swapped = diff.swap(job, PERSON, "vineflower");

        assertEquals(buildsBefore + 1, builds.get());
        assertEquals("Vineflower", swapped.currentEngine());
        assertEquals("SUCCESS", swapped.buildStatus());
        assertEquals(0, swapped.errorsInFile());
        assertEquals(6, swapped.result().compiledClasses());
        assertEquals(100, swapped.result().successRate());
        assertEquals(6, job.scorecard().compiledClasses());
        assertEquals(0, job.fileMarkers().errorsOf(PERSON));
        assertEquals(Files.readString(job.workDirectory().resolve("compare/vineflower").resolve(PERSON)),
                Files.readString(projectFile));
        assertEquals(cfrCode, Files.readString(job.workDirectory().resolve("compare/original").resolve(PERSON)));
        assertTrue(Files.readString(job.projectDirectory().resolve("summary-report.md")).contains("6 sınıf"),
                "the downloadable report follows the new build");
        assertEquals("Vineflower", diff.diff(job, PERSON).currentEngine());
        assertTrue(diff.diff(job, PERSON).primarySource().contains("Decompiled with CFR"),
                "the left side still shows CFR's code after the swap");

        SwapResult back = diff.swap(job, PERSON, "CFR");

        assertEquals("CFR", back.currentEngine());
        assertEquals(cfrCode, Files.readString(projectFile));
        assertEquals("FAILED", back.buildStatus());
        assertEquals(1, back.errorsInFile());
        assertEquals(5, job.scorecard().compiledClasses());
    }

    @Test
    void refusesPathsOutsideTheSourcesAndUnknownEngines() throws Exception {
        DecompilerDiffService diff = diffService();
        WebJob job = finishedCfrJob();
        waitUntilReady(diff, job);

        assertThrows(IllegalArgumentException.class, () -> diff.diff(job, "pom.xml"));
        assertThrows(IllegalArgumentException.class, () -> diff.diff(job, "src/main/java/../../../../secret.java"));
        assertThrows(IllegalArgumentException.class, () -> diff.swap(job, GREETING, "procyon"));
        assertNotEquals("Procyon", diff.diff(job, GREETING).currentEngine());
    }

    @Test
    void removesDecompilerErrorsOfSwappedFilesOnly() {
        DecompilationResult result = DecompilationResult.partialSuccess("CFR", List.of("A.java", "B.java"), List.of(
                new DecompilationError("a/A.class", DecompilationErrorType.CLASS_DECOMPILATION, "x"),
                new DecompilationError("a/B$1.class", DecompilationErrorType.CLASS_DECOMPILATION, "y")));

        DecompilationResult partly = DecompilerDiffService.withoutErrorsOf(result, Set.of("src/main/java/a/B.java"));
        DecompilationResult clean = DecompilerDiffService.withoutErrorsOf(result,
                Set.of("src/main/java/a/A.java", "src/main/java/a/B.java"));

        assertEquals(1, partly.errors().size());
        assertEquals("a/A.class", partly.errors().getFirst().entryName());
        assertTrue(clean.errors().isEmpty());
        assertEquals(tr.ibb.phoenix.decompile.DecompilationStatus.SUCCESS, clean.status());
    }

    @Test
    void failureNotesCountOnlyInComments() {
        assertTrue(DecompilerDiffService.hasFailureMarker("    /*\n     * WARNING - void declaration\n     * This method has failed to decompile.\n     */"));
        assertTrue(DecompilerDiffService.hasFailureMarker("   // $VF: Couldn't be decompiled"));
        assertFalse(DecompilerDiffService.hasFailureMarker("List.of(\"failed to decompile\", \"couldn't be decompiled\");"));
    }

    private Overview waitUntilReady(DecompilerDiffService diff, WebJob job) throws Exception {
        long deadline = System.currentTimeMillis() + 60_000;
        Overview overview = diff.overview(job);
        while (overview.state() == State.RUNNING && System.currentTimeMillis() < deadline) {
            Thread.sleep(100);
            overview = diff.overview(job);
        }
        assertEquals(State.READY, overview.state(), overview.error());
        return overview;
    }

    private DecompilerDiffService diffService() {
        return new DecompilerDiffService(selector(), fakeMaven, new ProjectSummaryReportGenerator());
    }

    private static DecompilerSelector selector() {
        return new DecompilerSelector(List.of(new CfrDecompiler(), new VineflowerDecompiler()), "cfr");
    }

    private WebJob finishedCfrJob() throws Exception {
        WebJobStore store = new WebJobStore(temporaryDirectory.resolve("jobs"), Duration.ofHours(1), Clock.systemUTC(), false);
        JarAnalysisService analysis = new JarAnalysisService(
                new JarInspector(),
                new JarClassAnalyzer(new ClassFileAnalyzer()),
                new FrameworkDetector(),
                new JarMetadataReader(),
                (jarPath, packages) -> new LibraryCatalogResult(List.of(), List.of()));
        RecoveredProjectGenerator generator = new RecoveredProjectGenerator(
                analysis,
                selector(),
                new JarResourceExtractor(),
                new MavenProjectDescriptorGenerator(new MavenPomGenerator(), new MissingLibraryExtractor()),
                new MavenSettingsWriter(URI.create("http://sdlc2:8282/artifactory/repo"), ""),
                fakeMaven,
                new ProjectSummaryReportGenerator());
        WebJobService service = new WebJobService(store, new JarInspector(), analysis, generator, selector(), Runnable::run);
        WebJob job = service.start(new MockMultipartFile("file", "legacy.jar", "application/java-archive",
                Files.readAllBytes(SIMPLE_JAR)), WebJobProfile.FULL, "cfr");
        assertEquals(WebJob.Status.SUCCEEDED, job.status());
        return job;
    }
}
