package tr.ibb.phoenix.web;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tr.ibb.phoenix.analysis.JarAnalysisReport;
import tr.ibb.phoenix.analysis.JarAnalysisService;
import tr.ibb.phoenix.analysis.RecoveredProjectGenerator;
import tr.ibb.phoenix.analysis.RecoveredProjectResult;
import tr.ibb.phoenix.analysis.RecoveryListener;
import tr.ibb.phoenix.analysis.RecoveryStage;
import tr.ibb.phoenix.archive.ApplicationClassEntry;
import tr.ibb.phoenix.archive.JarContents;
import tr.ibb.phoenix.archive.JarInspector;
import tr.ibb.phoenix.decompile.Decompiler;
import tr.ibb.phoenix.decompile.DecompilerSelector;
import tr.ibb.phoenix.web.WebJobViews.ArchiveSummary;
import tr.ibb.phoenix.web.WebJobViews.JobResult;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarFile;

/**
 * Starts recoveries for JARs uploaded in the web studio and runs them in the background,
 * reporting every stage and every Maven output line to the job.
 */
@Service
@ConditionalOnWebApplication
public class WebJobService implements DisposableBean {
    static final String SPRING_BOOT_LOADER_PREFIX = "org/springframework/boot/loader/";
    private static final String DEFAULT_FILE_NAME = "upload.jar";

    private final WebJobStore store;
    private final JarInspector jarInspector;
    private final JarAnalysisService analysisService;
    private final RecoveredProjectGenerator projectGenerator;
    private final DecompilerSelector decompilerSelector;
    private final Executor executor;
    private final ExecutorService ownedExecutor;

    @Autowired
    public WebJobService(
            WebJobStore store,
            JarInspector jarInspector,
            JarAnalysisService analysisService,
            RecoveredProjectGenerator projectGenerator,
            DecompilerSelector decompilerSelector,
            @Value("${phoenix.web.max-parallel-jobs:2}") int maxParallelJobs) {
        this(store, jarInspector, analysisService, projectGenerator, decompilerSelector,
                newJobExecutor(maxParallelJobs));
    }

    WebJobService(
            WebJobStore store,
            JarInspector jarInspector,
            JarAnalysisService analysisService,
            RecoveredProjectGenerator projectGenerator,
            DecompilerSelector decompilerSelector,
            Executor executor) {
        this.store = store;
        this.jarInspector = jarInspector;
        this.analysisService = analysisService;
        this.projectGenerator = projectGenerator;
        this.decompilerSelector = decompilerSelector;
        this.executor = executor;
        this.ownedExecutor = executor instanceof ExecutorService service ? service : null;
    }

    private static ExecutorService newJobExecutor(int maxParallelJobs) {
        if (maxParallelJobs <= 0) {
            throw new IllegalArgumentException("phoenix.web.max-parallel-jobs must be greater than zero");
        }
        AtomicInteger counter = new AtomicInteger();
        // Jobs beyond the limit wait in the queue and show as QUEUED.
        return Executors.newFixedThreadPool(maxParallelJobs, runnable -> {
            Thread thread = new Thread(runnable, "phoenix-web-job-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Saves the upload, checks that it is a JAR and starts the job in the background. */
    public WebJob start(MultipartFile file, WebJobProfile profile, String decompilerName) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new InvalidJobRequestException("Yüklenen dosya boş");
        }
        Decompiler decompiler;
        try {
            decompiler = decompilerSelector.getDecompiler(decompilerName);
        } catch (IllegalArgumentException unknown) {
            throw new InvalidJobRequestException("Bilinmeyen decompiler: " + decompilerName);
        }

        Path workDirectory = store.newWorkDirectory();
        try {
            Path jar = workDirectory.resolve("input").resolve(safeFileName(file.getOriginalFilename()));
            Files.createDirectories(jar.getParent());
            String sha256;
            try (InputStream input = file.getInputStream()) {
                sha256 = copyWithSha256(input, jar);
            }
            requireReadableJar(jar);

            WebJob job = new WebJob(UUID.randomUUID().toString(), jar.getFileName().toString(),
                    Files.size(jar), sha256, profile, decompiler.getName(), workDirectory, store.now());
            store.add(job);
            executor.execute(() -> run(job, jar, decompiler));
            return job;
        } catch (IOException | RuntimeException failure) {
            WebJobStore.deleteRecursively(workDirectory);
            throw failure;
        }
    }

    /** Runs the job's stages; any failure is recorded on the job and never thrown. */
    void run(WebJob job, Path jar, Decompiler decompiler) {
        job.markRunning();
        try {
            job.stageStarted(RecoveryStage.ARCHIVE);
            JarContents contents = jarInspector.inspect(jar);
            ArchiveSummary summary = summarize(contents);
            job.archiveSummary(summary);
            job.log("[phoenix] " + summary.archiveType() + ": " + summary.applicationClasses()
                    + " uygulama sınıfı, " + summary.loaderClasses() + " loader sınıfı ayıklandı");
            job.stageFinished(RecoveryStage.ARCHIVE, summary.archiveType() + ", "
                    + summary.applicationClasses() + " sınıf");

            Path output = job.workDirectory().resolve("output").resolve(baseName(job.fileName()));
            if (job.profile() == WebJobProfile.QUICK) {
                runQuickScan(job, jar, output);
            } else {
                runFullRecovery(job, jar, output, decompiler);
            }
        } catch (Exception failure) {
            String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            job.log("[phoenix] HATA: " + message);
            job.fail(message);
        }
    }

    private void runQuickScan(WebJob job, Path jar, Path output) throws IOException {
        job.stageStarted(RecoveryStage.ANALYSIS);
        JarAnalysisReport report = analysisService.analyze(jar);
        Files.createDirectories(output);
        Files.writeString(output.resolve("analysis-report.json"), analysisService.toJson(report));
        job.stageFinished(RecoveryStage.ANALYSIS, report.classes().size() + " sınıf okundu, "
                + report.libraryCatalog().size() + " kütüphane bulundu");
        String skipped = "Hızlı röntgende çalışmaz";
        for (RecoveryStage stage : new RecoveryStage[] {
                RecoveryStage.DECOMPILE, RecoveryStage.PROJECT, RecoveryStage.BUILD, RecoveryStage.REPORT}) {
            job.stageSkipped(stage, skipped);
        }
        job.log("[phoenix] Hızlı röntgen tamamlandı: analysis-report.json yazıldı");
        job.succeed(null, Scorecard.ofAnalysis(report), output);
    }

    private void runFullRecovery(WebJob job, Path jar, Path output, Decompiler decompiler) throws IOException {
        RecoveryListener listener = new RecoveryListener() {
            @Override
            public void stageStarted(RecoveryStage stage) {
                job.stageStarted(stage);
            }

            @Override
            public void stageFinished(RecoveryStage stage, String detail) {
                job.stageFinished(stage, detail);
                job.log("[phoenix] " + detail);
            }

            @Override
            public void stageFailed(RecoveryStage stage, String detail) {
                job.stageFailed(stage, detail);
                job.log("[phoenix] " + detail);
            }

            @Override
            public void log(String line) {
                job.log(line);
            }
        };
        RecoveredProjectResult result = projectGenerator.generate(jar, output, decompiler, listener);
        job.attachRecovery(result);
        job.succeed(new JobResult(
                        result.summaryReport().compiledClasses(),
                        result.summaryReport().totalClasses(),
                        result.buildResult().status().name()),
                Scorecard.of(result),
                result.projectDirectory(),
                FileMarkers.of(result.buildResult().compilationErrors(), result.decompilation().errors()));
    }

    /** Archive type, the developer's top-level classes and the Spring Boot launcher classes. */
    static ArchiveSummary summarize(JarContents contents) {
        boolean springBoot = contents.classFiles().stream().anyMatch(name -> name.startsWith("BOOT-INF/"))
                || contents.resourceFiles().stream().anyMatch(name -> name.startsWith("BOOT-INF/"));
        int applicationClasses = (int) contents.applicationClasses().stream()
                .filter(ApplicationClassEntry::topLevel)
                .count();
        int loaderClasses = (int) contents.classFiles().stream()
                .filter(name -> name.startsWith(SPRING_BOOT_LOADER_PREFIX))
                .count();
        return new ArchiveSummary(springBoot ? "Spring Boot Fat-JAR" : "Standart JAR",
                applicationClasses, loaderClasses);
    }

    /** Keeps only a plain file name ending in .jar, so "../x.jar" cannot leave the work folder. */
    static String safeFileName(String originalFileName) {
        if (originalFileName == null || originalFileName.isBlank()) {
            return DEFAULT_FILE_NAME;
        }
        String name = originalFileName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.startsWith(".") || !name.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return DEFAULT_FILE_NAME;
        }
        return name;
    }

    static String baseName(String fileName) {
        return fileName.toLowerCase(Locale.ROOT).endsWith(".jar")
                ? fileName.substring(0, fileName.length() - 4) : fileName;
    }

    private static String copyWithSha256(InputStream input, Path target) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("SHA-256 is not available", missing);
        }
        try (DigestInputStream digesting = new DigestInputStream(input, digest)) {
            Files.copy(digesting, target);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void requireReadableJar(Path jar) {
        try (JarFile ignored = new JarFile(jar.toFile())) {
            // Opening the archive is enough to reject files that are not ZIP/JAR archives.
        } catch (IOException notAJar) {
            throw new InvalidJobRequestException("Yüklenen dosya geçerli bir JAR değil");
        }
    }

    @Override
    public void destroy() {
        if (ownedExecutor != null) {
            ownedExecutor.shutdownNow();
        }
    }
}
