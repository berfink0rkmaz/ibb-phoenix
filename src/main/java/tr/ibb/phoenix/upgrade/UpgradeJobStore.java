package tr.ibb.phoenix.upgrade;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Keeps the Java version conversion jobs and their work folders. A job, and its folder, is deleted
 * once the retention time (phoenix.web.job-retention, one hour by default) has passed after it
 * finished; a job that was never started counts from when it was created. A check runs every minute.
 */
@Component
@ConditionalOnWebApplication
public class UpgradeJobStore implements DisposableBean {
    /** Folders that are not copied: build output, version control and IDE settings. */
    static final Set<String> SKIPPED_FOLDERS = Set.of("target", ".git", ".idea", ".vscode", ".settings");

    private static final String FOLDER_PREFIX = "upgrade-";

    private final Map<String, UpgradeJob> jobs = new ConcurrentHashMap<>();
    private final Path rootDirectory;
    private final Duration retention;
    private final Clock clock;
    private final ScheduledExecutorService cleaner;

    @Autowired
    public UpgradeJobStore(@Value("${phoenix.web.job-retention:PT1H}") Duration retention) throws IOException {
        this(Path.of(System.getProperty("java.io.tmpdir"), "ibb-phoenix-upgrade"), retention, Clock.systemUTC(), true);
    }

    UpgradeJobStore(Path rootDirectory, Duration retention, Clock clock, boolean scheduleCleanup) throws IOException {
        if (retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("Job retention must be greater than zero");
        }
        this.rootDirectory = Files.createDirectories(rootDirectory.toAbsolutePath().normalize());
        this.retention = retention;
        this.clock = clock;
        // Folders left behind by an earlier run of the application are cleaned up too.
        deleteStaleFolders();
        if (scheduleCleanup) {
            cleaner = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "phoenix-upgrade-job-cleaner");
                thread.setDaemon(true);
                return thread;
            });
            cleaner.scheduleWithFixedDelay(this::removeExpired, 1, 1, TimeUnit.MINUTES);
        } else {
            cleaner = null;
        }
    }

    /**
     * Creates a job for a Maven project folder: the project is copied to {@code before/} and
     * {@code after/}, without build output, version control and IDE folders, and without links.
     * The source Java release is read from the copied pom.xml ({@link SourceReleaseDetector}).
     *
     * @param recoveryJobId the recovery job the project came from; null for an uploaded project
     */
    public UpgradeJob create(Path projectRoot, String projectName, String recoveryJobId) throws IOException {
        if (!Files.isDirectory(projectRoot)) {
            throw new IllegalArgumentException("Proje klasörü bulunamadı: " + projectRoot);
        }
        String id = UUID.randomUUID().toString();
        Path workDirectory = Files.createDirectory(rootDirectory.resolve(FOLDER_PREFIX + id));
        UpgradeJob job = new UpgradeJob(id, projectName, recoveryJobId, workDirectory, clock);
        try {
            copyProject(projectRoot, job.beforeDirectory());
            copyProject(projectRoot, job.afterDirectory());
            job.detectedJavaVersion(SourceReleaseDetector.detect(job.beforeDirectory()));
        } catch (IOException | RuntimeException copyFailed) {
            deleteRecursively(workDirectory);
            throw copyFailed;
        }
        jobs.put(id, job);
        return job;
    }

    /**
     * Creates a job for an uploaded Maven project ZIP: the ZIP is opened straight into
     * {@code before/} (see {@link ProjectArchiveImporter}), then {@code before/} is copied to
     * {@code after/}. The ZIP file itself is not kept by the job. The source Java release is read
     * from the pom.xml ({@link SourceReleaseDetector}).
     *
     * @throws IllegalArgumentException when the ZIP cannot be read or holds no Maven project
     */
    public UpgradeJob createFromZip(Path zipFile, String projectName) throws IOException {
        String id = UUID.randomUUID().toString();
        Path workDirectory = Files.createDirectory(rootDirectory.resolve(FOLDER_PREFIX + id));
        UpgradeJob job = new UpgradeJob(id, projectName, null, workDirectory, clock);
        try {
            ProjectArchiveImporter.extract(zipFile, job.beforeDirectory());
            copyProject(job.beforeDirectory(), job.afterDirectory());
            job.detectedJavaVersion(SourceReleaseDetector.detect(job.beforeDirectory()));
        } catch (IOException | RuntimeException importFailed) {
            deleteRecursively(workDirectory);
            throw importFailed;
        }
        jobs.put(id, job);
        return job;
    }

    public Optional<UpgradeJob> find(String id) {
        return Optional.ofNullable(id == null ? null : jobs.get(id));
    }

    /** Jobs within the retention time, newest first. */
    public List<UpgradeJob> recent() {
        return jobs.values().stream()
                .filter(job -> !expired(job))
                .sorted(Comparator.comparing(UpgradeJob::createdAt).reversed())
                .toList();
    }

    /** Deletes expired jobs with their folders. A running job is never deleted. */
    void removeExpired() {
        for (UpgradeJob job : List.copyOf(jobs.values())) {
            if (expired(job)) {
                jobs.remove(job.id());
                deleteRecursively(job.workDirectory());
            }
        }
    }

    private boolean expired(UpgradeJob job) {
        Instant since = switch (job.state()) {
            case RUNNING -> null;
            case NONE -> job.createdAt();
            case READY, FAILED -> job.finishedAt();
        };
        return since != null && since.plus(retention).isBefore(clock.instant());
    }

    /** Copies a folder tree; skipped folders and symbolic links are left out. */
    static void copyProject(Path source, Path target) throws IOException {
        Path root = source.toAbsolutePath().normalize();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                if (!directory.equals(root) && SKIPPED_FOLDERS.contains(directory.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(target.resolve(root.relativize(directory).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (attributes.isRegularFile()) {
                    Files.copy(file, target.resolve(root.relativize(file).toString()), StandardCopyOption.COPY_ATTRIBUTES);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void deleteStaleFolders() throws IOException {
        Instant limit = clock.instant().minus(retention);
        try (Stream<Path> folders = Files.list(rootDirectory)) {
            for (Path folder : folders.toList()) {
                if (folder.getFileName().toString().startsWith(FOLDER_PREFIX)
                        && Files.getLastModifiedTime(folder).toInstant().isBefore(limit)) {
                    deleteRecursively(folder);
                }
            }
        }
    }

    /** Best-effort removal; a file that cannot be deleted now is tried again on the next run. */
    static void deleteRecursively(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Ignored on purpose, see method comment.
                }
            });
        } catch (IOException ignored) {
            // Ignored on purpose, see method comment.
        }
    }

    @Override
    public void destroy() {
        if (cleaner != null) {
            cleaner.shutdownNow();
        }
    }
}
