package tr.ibb.phoenix.web;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Keeps the web jobs and their work folders. A finished job, and its folder, is deleted once it is
 * older than the retention time (one hour by default); a check runs every minute.
 */
@Component
@ConditionalOnWebApplication
public class WebJobStore implements DisposableBean {
    private final Map<String, WebJob> jobs = new ConcurrentHashMap<>();
    private final Path rootDirectory;
    private final Duration retention;
    private final Clock clock;
    private final ScheduledExecutorService cleaner;

    @Autowired
    public WebJobStore(
            @Value("${phoenix.web.work-directory:}") String workDirectory,
            @Value("${phoenix.web.job-retention:PT1H}") Duration retention) throws IOException {
        this(workDirectory == null || workDirectory.isBlank()
                        ? Path.of(System.getProperty("java.io.tmpdir"), "ibb-phoenix-web")
                        : Path.of(workDirectory),
                retention, Clock.systemUTC(), true);
    }

    WebJobStore(Path rootDirectory, Duration retention, Clock clock, boolean scheduleCleanup) throws IOException {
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
                Thread thread = new Thread(runnable, "phoenix-web-job-cleaner");
                thread.setDaemon(true);
                return thread;
            });
            cleaner.scheduleWithFixedDelay(this::removeExpired, 1, 1, TimeUnit.MINUTES);
        } else {
            cleaner = null;
        }
    }

    Instant now() {
        return clock.instant();
    }

    /** Creates an empty, uniquely named work folder for a new job. */
    Path newWorkDirectory() throws IOException {
        return Files.createDirectory(rootDirectory.resolve("job-" + UUID.randomUUID()));
    }

    void add(WebJob job) {
        jobs.put(job.id(), job);
    }

    public Optional<WebJob> find(String id) {
        return Optional.ofNullable(id == null ? null : jobs.get(id));
    }

    /** Jobs that are still running or finished within the retention time, newest first. */
    public List<WebJob> recent() {
        return jobs.values().stream()
                .filter(job -> !expired(job))
                .sorted(Comparator.comparing(WebJob::createdAt).reversed())
                .toList();
    }

    /** Deletes finished jobs older than the retention time, with their folders. */
    void removeExpired() {
        for (WebJob job : List.copyOf(jobs.values())) {
            if (expired(job)) {
                jobs.remove(job.id());
                deleteRecursively(job.workDirectory());
            }
        }
    }

    private boolean expired(WebJob job) {
        Instant finishedAt = job.finishedAt();
        return finishedAt != null && finishedAt.plus(retention).isBefore(now());
    }

    private void deleteStaleFolders() throws IOException {
        Instant limit = now().minus(retention);
        try (Stream<Path> folders = Files.list(rootDirectory)) {
            for (Path folder : folders.toList()) {
                FileTime modified = Files.getLastModifiedTime(folder);
                if (folder.getFileName().toString().startsWith("job-") && modified.toInstant().isBefore(limit)) {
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
