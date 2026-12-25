package tr.ibb.phoenix.web;

import org.springframework.stereotype.Service;
import tr.ibb.phoenix.analysis.MavenBuildResult;
import tr.ibb.phoenix.analysis.ProjectBuildRunner;
import tr.ibb.phoenix.analysis.ProjectSummaryReport;
import tr.ibb.phoenix.analysis.ProjectSummaryReportGenerator;
import tr.ibb.phoenix.analysis.RecoveredProjectResult;
import tr.ibb.phoenix.decompile.DecompilationError;
import tr.ibb.phoenix.decompile.DecompilationResult;
import tr.ibb.phoenix.decompile.DecompilationWorkspace;
import tr.ibb.phoenix.decompile.Decompiler;
import tr.ibb.phoenix.decompile.DecompilerSelector;
import tr.ibb.phoenix.web.WebJobViews.JobResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * Tab 2 of the studio: compares the job's decompiler (for example CFR) with the other engine
 * (Vineflower) class by class, and swaps a single class to the other engine's output and runs
 * Maven again.
 *
 * <p>The other engine runs once per job, in the background, into
 * {@code <job>/compare/<engine>/src/main/java}. The project file a swap overwrites is first
 * copied to {@code <job>/compare/original/}, so the class can be switched back.
 */
@Service
public class DecompilerDiffService {
    static final String SOURCE_ROOT = "src/main/java/";
    private static final List<String> FAILURE_MARKERS = List.of("failed to decompile", "couldn't be decompiled");

    public enum State { RUNNING, READY, FAILED }

    /**
     * One row of the class picker.
     *
     * @param review        true when the class should be looked at; such rows come first
     * @param reasons       why, in Turkish, for the "İnceleme Önerilir" label
     * @param currentEngine the engine whose code is in the project now
     */
    public record ClassEntry(String path, boolean review, List<String> reasons, String currentEngine) {
        public ClassEntry {
            reasons = List.copyOf(reasons);
        }
    }

    public record Overview(State state, String primaryEngine, String alternativeEngine, String error,
                           List<ClassEntry> classes) {
        public Overview {
            classes = List.copyOf(classes);
        }
    }

    /** Both engines' code for one class; a source is null when that engine wrote no file. */
    public record ClassDiff(String path, String primaryEngine, String alternativeEngine,
                            String primarySource, String alternativeSource, String currentEngine) {
    }

    /** The new numbers after a swap, for the score cards and the file tree. */
    public record SwapResult(String path, String currentEngine, String buildStatus,
                             JobResult result, Scorecard scorecard, int errorsInFile) {
    }

    private record AlternativeRun(String engine, Path root, CompletableFuture<DecompilationResult> future) {
    }

    private final DecompilerSelector decompilerSelector;
    private final ProjectBuildRunner buildRunner;
    private final ProjectSummaryReportGenerator summaryReportGenerator;
    private final ExecutorService executor;
    private final Map<String, AlternativeRun> runs = new ConcurrentHashMap<>();
    private final Map<String, Object> jobLocks = new ConcurrentHashMap<>();

    public DecompilerDiffService(
            DecompilerSelector decompilerSelector,
            ProjectBuildRunner buildRunner,
            ProjectSummaryReportGenerator summaryReportGenerator) {
        this.decompilerSelector = decompilerSelector;
        this.buildRunner = buildRunner;
        this.summaryReportGenerator = summaryReportGenerator;
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "phoenix-compare");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** The engine that is not the job's own, e.g. "Vineflower" for a CFR job. */
    String alternativeEngine(WebJob job) {
        return decompilerSelector.availableNames().stream()
                .filter(name -> !name.equalsIgnoreCase(job.decompiler()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Karşılaştırma için ikinci bir decompiler yok"));
    }

    /** Starts the other engine the first time it is asked for, then lists the classes. */
    public Overview overview(WebJob job) throws IOException {
        AlternativeRun run = startAlternative(job);
        String alternative = run.engine();
        if (!run.future().isDone()) {
            return new Overview(State.RUNNING, job.decompiler(), alternative, null, List.of());
        }
        if (run.future().isCompletedExceptionally()) {
            String message;
            try {
                run.future().join();
                message = "";
            } catch (RuntimeException failure) {
                Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                message = cause.getMessage();
            }
            return new Overview(State.FAILED, job.decompiler(), alternative,
                    alternative + " çalıştırılamadı: " + message, List.of());
        }
        return new Overview(State.READY, job.decompiler(), alternative, null, classes(job, run));
    }

    public ClassDiff diff(WebJob job, String path) throws IOException {
        AlternativeRun run = readyRun(job);
        Path project = job.projectDirectory();
        Path projectFile = javaSource(project, path);
        Path original = ProjectFiles.resolveInside(backupRoot(job), path).orElseThrow();
        Path alternativeFile = javaSource(run.root(), path);
        String primary = read(Files.isRegularFile(original) ? original : projectFile);
        String alternative = read(alternativeFile);
        if (primary == null && alternative == null) {
            throw new IllegalArgumentException("Bu sınıf iki motorun çıktısında da yok: " + path);
        }
        return new ClassDiff(path, job.decompiler(), run.engine(), primary, alternative,
                currentEngine(job, run, path));
    }

    /**
     * Puts {@code engine}'s code for one class into the project, runs Maven and updates the job.
     * Only one swap per job runs at a time.
     */
    public SwapResult swap(WebJob job, String path, String engine) throws IOException {
        AlternativeRun run = readyRun(job);
        boolean toAlternative = engine.equalsIgnoreCase(run.engine());
        if (!toAlternative && !engine.equalsIgnoreCase(job.decompiler())) {
            throw new IllegalArgumentException("Bilinmeyen motor: " + engine);
        }
        synchronized (jobLocks.computeIfAbsent(job.id(), id -> new Object())) {
            Path project = job.projectDirectory();
            Path projectFile = javaSource(project, path);
            Path backup = ProjectFiles.resolveInside(backupRoot(job), path).orElseThrow();
            if (toAlternative) {
                Path alternativeFile = javaSource(run.root(), path);
                if (!Files.isRegularFile(alternativeFile)) {
                    throw new IllegalArgumentException(run.engine() + " bu sınıf için dosya üretmedi: " + path);
                }
                if (!Files.exists(backup) && Files.isRegularFile(projectFile)) {
                    Files.createDirectories(backup.getParent());
                    Files.copy(projectFile, backup);
                }
                Files.createDirectories(projectFile.getParent());
                Files.copy(alternativeFile, projectFile, StandardCopyOption.REPLACE_EXISTING);
            } else if (Files.isRegularFile(backup)) {
                Files.copy(backup, projectFile, StandardCopyOption.REPLACE_EXISTING);
            }
            return rebuild(job, run, path);
        }
    }

    private SwapResult rebuild(WebJob job, AlternativeRun run, String path) throws IOException {
        RecoveredProjectResult original = job.originalRecovery();
        if (original == null) {
            throw new IllegalStateException("Bu işin kurtarma sonucu yok");
        }
        Path project = job.projectDirectory();
        MavenBuildResult build = buildRunner.cleanCompile(project, original.descriptor().javaRelease(), line -> { });
        // A class that now uses the other engine's code no longer carries the first engine's errors.
        Set<String> swapped = swappedFiles(job, run);
        DecompilationResult decompilation = withoutErrorsOf(original.decompilation(), swapped);
        ProjectSummaryReport summary = summaryReportGenerator.generate(
                project, original.analysisReport(), decompilation, build, original.descriptor());
        summaryReportGenerator.write(project, summary);
        RecoveredProjectResult updated = new RecoveredProjectResult(project, original.analysisReport(),
                decompilation, original.copiedResources(), original.descriptor(), build, summary);
        JobResult jobResult = new JobResult(summary.compiledClasses(), summary.totalClasses(), build.status().name());
        Scorecard scorecard = Scorecard.of(updated);
        FileMarkers markers = FileMarkers.of(build.compilationErrors(), decompilation.errors());
        job.rebuilt(updated, jobResult, scorecard, markers);
        return new SwapResult(path, currentEngine(job, run, path), build.status().name(),
                jobResult, scorecard, markers.errorsOf(path));
    }

    static DecompilationResult withoutErrorsOf(DecompilationResult result, Set<String> files) {
        List<DecompilationError> errors = result.errors().stream()
                .filter(error -> !files.contains(FileMarkers.sourceFileOf(error.entryName())))
                .toList();
        if (errors.size() == result.errors().size()) {
            return result;
        }
        if (errors.isEmpty()) {
            return DecompilationResult.success(result.decompilerName(), result.generatedFiles());
        }
        return result.generatedFiles().isEmpty()
                ? DecompilationResult.failed(result.decompilerName(), errors)
                : DecompilationResult.partialSuccess(result.decompilerName(), result.generatedFiles(), errors);
    }

    private AlternativeRun startAlternative(WebJob job) {
        if (job.profile() != WebJobProfile.FULL || job.projectDirectory() == null || job.originalRecovery() == null) {
            throw new IllegalStateException("Karşılaştırma yalnızca biten tam kurtarma işlerinde yapılır");
        }
        return runs.computeIfAbsent(job.id(), id -> {
            String engine = alternativeEngine(job);
            Path root = job.workDirectory().resolve("compare").resolve(engine.toLowerCase(Locale.ROOT));
            Decompiler decompiler = decompilerSelector.getDecompiler(engine);
            CompletableFuture<DecompilationResult> future = CompletableFuture.supplyAsync(() -> {
                try {
                    Files.createDirectories(root);
                    try (DecompilationWorkspace workspace = DecompilationWorkspace.prepare(inputJar(job))) {
                        return decompiler.decompile(workspace.input(), root);
                    }
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }, executor);
            return new AlternativeRun(engine, root, future);
        });
    }

    private AlternativeRun readyRun(WebJob job) {
        AlternativeRun run = startAlternative(job);
        if (!run.future().isDone() || run.future().isCompletedExceptionally()) {
            throw new IllegalStateException(run.engine() + " çıktısı henüz hazır değil");
        }
        return run;
    }

    private List<ClassEntry> classes(WebJob job, AlternativeRun run) throws IOException {
        Path project = job.projectDirectory();
        Set<String> paths = new TreeSet<>();
        paths.addAll(javaFiles(project));
        paths.addAll(javaFiles(run.root()));
        paths.addAll(javaFiles(backupRoot(job)));
        Set<String> alternativeWarnings = new HashSet<>();
        for (DecompilationError error : run.future().join().errors()) {
            String file = FileMarkers.sourceFileOf(error.entryName());
            if (file != null) {
                alternativeWarnings.add(file);
            }
        }
        FileMarkers markers = job.fileMarkers();
        FileMarkers originalMarkers = FileMarkers.of(List.of(), job.originalRecovery().decompilation().errors());
        String primary = job.decompiler();
        List<ClassEntry> entries = new ArrayList<>();
        for (String path : paths) {
            List<String> reasons = new ArrayList<>();
            Path backup = ProjectFiles.resolveInside(backupRoot(job), path).orElseThrow();
            String primarySource = read(Files.isRegularFile(backup) ? backup : javaSource(project, path));
            String alternativeSource = read(javaSource(run.root(), path));
            if (primarySource == null) {
                reasons.add(primary + " bu sınıfı üretmedi");
            } else if (hasFailureMarker(primarySource) || originalMarkers.warningsOf(path) > 0) {
                reasons.add(primary + " çeviremedi");
            }
            if (alternativeSource == null) {
                reasons.add(run.engine() + " bu sınıfı üretmedi");
            } else if (hasFailureMarker(alternativeSource) || alternativeWarnings.contains(path)) {
                reasons.add(run.engine() + " çeviremedi");
            }
            int errors = markers.errorsOf(path);
            if (errors > 0) {
                reasons.add(errors + " derleme hatası");
            }
            entries.add(new ClassEntry(path, !reasons.isEmpty(), reasons, currentEngine(job, run, path)));
        }
        entries.sort(Comparator.comparing((ClassEntry entry) -> !entry.review()).thenComparing(ClassEntry::path));
        return entries;
    }

    private String currentEngine(WebJob job, AlternativeRun run, String path) throws IOException {
        Path backup = ProjectFiles.resolveInside(backupRoot(job), path).orElseThrow();
        if (!Files.isRegularFile(backup)) {
            return job.decompiler();
        }
        String current = read(javaSource(job.projectDirectory(), path));
        String alternative = read(javaSource(run.root(), path));
        return current != null && current.equals(alternative) ? run.engine() : job.decompiler();
    }

    private Set<String> swappedFiles(WebJob job, AlternativeRun run) throws IOException {
        Set<String> swapped = new HashSet<>();
        for (String path : javaFiles(backupRoot(job))) {
            if (run.engine().equals(currentEngine(job, run, path))) {
                swapped.add(path);
            }
        }
        return swapped;
    }

    /**
     * True when a decompiler left its "could not decompile" note in a comment. The same words
     * inside a string literal (a program that itself talks about decompilers) do not count.
     */
    static boolean hasFailureMarker(String source) {
        for (String line : source.split("\\R")) {
            String lower = line.toLowerCase(Locale.ROOT);
            for (String marker : FAILURE_MARKERS) {
                int at = lower.indexOf(marker);
                if (at >= 0 && inComment(line, at)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean inComment(String line, int index) {
        String before = line.substring(0, index);
        if (before.chars().filter(c -> c == '"').count() % 2 == 1) {
            return false;
        }
        return before.contains("//") || before.contains("/*") || line.stripLeading().startsWith("*");
    }

    /** The project-relative ".java" path inside {@code root}; anything else is refused. */
    private static Path javaSource(Path root, String path) {
        if (path == null || !path.startsWith(SOURCE_ROOT) || !path.endsWith(".java")) {
            throw new IllegalArgumentException("Geçersiz sınıf yolu: " + path);
        }
        return ProjectFiles.resolveInside(root, path)
                .orElseThrow(() -> new IllegalArgumentException("Geçersiz sınıf yolu: " + path));
    }

    private static Path backupRoot(WebJob job) {
        return job.workDirectory().resolve("compare").resolve("original");
    }

    /** "src/main/java/..." paths of every .java file under {@code root}/src/main/java. */
    private static List<String> javaFiles(Path root) throws IOException {
        Path sources = root.resolve(SOURCE_ROOT);
        if (!Files.isDirectory(sources)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(sources)) {
            return walk.filter(Files::isRegularFile)
                    .filter(file -> file.toString().endsWith(".java"))
                    .map(file -> root.relativize(file).toString().replace('\\', '/'))
                    .toList();
        }
    }

    private static Path inputJar(WebJob job) throws IOException {
        try (Stream<Path> files = Files.list(job.workDirectory().resolve("input"))) {
            return files.filter(file -> file.getFileName().toString().endsWith(".jar"))
                    .findFirst()
                    .orElseThrow(() -> new IOException("Yüklenen JAR bulunamadı"));
        }
    }

    private static String read(Path file) throws IOException {
        return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
    }
}
