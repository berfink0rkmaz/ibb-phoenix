package tr.ibb.phoenix.web;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tr.ibb.phoenix.analysis.RecoveredProjectResult;
import tr.ibb.phoenix.analysis.RecoveryStage;
import tr.ibb.phoenix.web.WebJobViews.ArchiveSummary;
import tr.ibb.phoenix.web.WebJobViews.JobResult;
import tr.ibb.phoenix.web.WebJobViews.JobView;
import tr.ibb.phoenix.web.WebJobViews.StageView;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * One uploaded JAR and its recovery, from upload until it is deleted an hour after it finished.
 * All changes go through synchronized methods, which also send them to the open progress windows
 * (SSE connections) in the same order.
 */
public final class WebJob {
    /** At most this many console lines are kept; older lines are dropped and counted. */
    static final int MAX_LOG_LINES = 5000;

    public enum Status { QUEUED, RUNNING, SUCCEEDED, FAILED }

    public enum StageStatus { PENDING, RUNNING, DONE, FAILED, SKIPPED }

    private static final Map<RecoveryStage, String> STAGE_LABELS = Map.of(
            RecoveryStage.ARCHIVE, "Arşiv inceleme",
            RecoveryStage.ANALYSIS, "Bytecode ve kütüphane analizi",
            RecoveryStage.DECOMPILE, "Kaynak koda çevirme",
            RecoveryStage.PROJECT, "Maven projesi oluşturma",
            RecoveryStage.BUILD, "Maven derlemesi",
            RecoveryStage.REPORT, "Özet rapor");

    private final String id;
    private final String fileName;
    private final long sizeBytes;
    private final String sha256;
    private final WebJobProfile profile;
    private final String decompiler;
    private final Path workDirectory;
    private final Instant createdAt;

    private final Map<RecoveryStage, StageStatus> stageStatuses = new EnumMap<>(RecoveryStage.class);
    private final Map<RecoveryStage, String> stageDetails = new EnumMap<>(RecoveryStage.class);
    private final ArrayDeque<String> logs = new ArrayDeque<>();
    private final List<SseEmitter> emitters = new ArrayList<>();

    private Status status = Status.QUEUED;
    private long startedNanos;
    private long finishedNanos;
    private Instant finishedAt;
    private ArchiveSummary archive;
    private JobResult result;
    private Scorecard scorecard;
    private Path projectDirectory;
    private FileMarkers fileMarkers = FileMarkers.NONE;
    /** The full recovery result, kept so a single class can be swapped and the project rebuilt. */
    private RecoveredProjectResult recovery;
    /** The result as the recovery left it, before any class was swapped in the studio. */
    private RecoveredProjectResult originalRecovery;
    private String errorMessage;
    private int droppedLogLines;

    WebJob(String id, String fileName, long sizeBytes, String sha256, WebJobProfile profile,
           String decompiler, Path workDirectory, Instant createdAt) {
        this.id = Objects.requireNonNull(id);
        this.fileName = Objects.requireNonNull(fileName);
        this.sizeBytes = sizeBytes;
        this.sha256 = Objects.requireNonNull(sha256);
        this.profile = Objects.requireNonNull(profile);
        this.decompiler = Objects.requireNonNull(decompiler);
        this.workDirectory = Objects.requireNonNull(workDirectory);
        this.createdAt = Objects.requireNonNull(createdAt);
        for (RecoveryStage stage : RecoveryStage.values()) {
            stageStatuses.put(stage, StageStatus.PENDING);
        }
    }

    public String id() {
        return id;
    }

    public String fileName() {
        return fileName;
    }

    public WebJobProfile profile() {
        return profile;
    }

    public String decompiler() {
        return decompiler;
    }

    public Path workDirectory() {
        return workDirectory;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public synchronized Status status() {
        return status;
    }

    public synchronized Instant finishedAt() {
        return finishedAt;
    }

    public synchronized JobResult result() {
        return result;
    }

    public synchronized Scorecard scorecard() {
        return scorecard;
    }

    /** The generated project's folder, once the job has succeeded; null before. */
    public synchronized Path projectDirectory() {
        return projectDirectory;
    }

    /** Error and warning counts per project file, for the dots in the file tree. */
    public synchronized FileMarkers fileMarkers() {
        return fileMarkers;
    }

    public synchronized RecoveredProjectResult recovery() {
        return recovery;
    }

    public synchronized RecoveredProjectResult originalRecovery() {
        return originalRecovery;
    }

    synchronized void attachRecovery(RecoveredProjectResult result) {
        recovery = result;
        originalRecovery = result;
    }

    /**
     * New numbers after the studio replaced a class and Maven ran again. The job stays SUCCEEDED;
     * only the cards, the file markers and the stored result change.
     */
    synchronized void rebuilt(RecoveredProjectResult result, JobResult jobResult, Scorecard jobScorecard, FileMarkers markers) {
        recovery = result;
        this.result = jobResult;
        scorecard = jobScorecard;
        fileMarkers = markers == null ? FileMarkers.NONE : markers;
    }

    public synchronized boolean finished() {
        return status == Status.SUCCEEDED || status == Status.FAILED;
    }

    synchronized void markRunning() {
        status = Status.RUNNING;
        startedNanos = System.nanoTime();
        publish("status", view(false));
    }

    synchronized void stageStarted(RecoveryStage stage) {
        stageStatuses.put(stage, StageStatus.RUNNING);
        publish("stage", stageView(stage));
    }

    synchronized void stageFinished(RecoveryStage stage, String detail) {
        stageStatuses.put(stage, StageStatus.DONE);
        stageDetails.put(stage, detail);
        publish("stage", stageView(stage));
    }

    synchronized void stageFailed(RecoveryStage stage, String detail) {
        stageStatuses.put(stage, StageStatus.FAILED);
        stageDetails.put(stage, detail);
        publish("stage", stageView(stage));
    }

    synchronized void stageSkipped(RecoveryStage stage, String detail) {
        stageStatuses.put(stage, StageStatus.SKIPPED);
        stageDetails.put(stage, detail);
        publish("stage", stageView(stage));
    }

    synchronized void archiveSummary(ArchiveSummary summary) {
        archive = summary;
        publish("archive", summary);
    }

    synchronized void log(String line) {
        // Secrets are masked before the line is kept or sent to the browser.
        line = LogRedactor.redact(line);
        if (logs.size() == MAX_LOG_LINES) {
            logs.removeFirst();
            droppedLogLines++;
        }
        logs.addLast(line);
        publish("log", line);
    }

    synchronized void succeed(JobResult jobResult) {
        succeed(jobResult, null, null);
    }

    /**
     * @param jobScorecard     the studio cards; null if there is nothing to show
     * @param projectFolder    the generated project (or, for a quick scan, the analysis folder)
     */
    synchronized void succeed(JobResult jobResult, Scorecard jobScorecard, Path projectFolder) {
        succeed(jobResult, jobScorecard, projectFolder, FileMarkers.NONE);
    }

    /** @param markers error and warning counts per file of the generated project */
    synchronized void succeed(JobResult jobResult, Scorecard jobScorecard, Path projectFolder, FileMarkers markers) {
        fileMarkers = markers == null ? FileMarkers.NONE : markers;
        result = jobResult;
        scorecard = jobScorecard;
        projectDirectory = projectFolder;
        finish(Status.SUCCEEDED);
    }

    /** Marks the running stage as failed and ends the job. */
    synchronized void fail(String message) {
        errorMessage = message;
        stageStatuses.replaceAll((stage, current) -> current == StageStatus.RUNNING ? StageStatus.FAILED : current);
        finish(Status.FAILED);
    }

    private void finish(Status finalStatus) {
        status = finalStatus;
        finishedNanos = System.nanoTime();
        finishedAt = Instant.now();
        publish("finished", view(false));
        List<SseEmitter> open = List.copyOf(emitters);
        emitters.clear();
        for (SseEmitter emitter : open) {
            emitter.complete();
        }
    }

    /**
     * Sends the whole current state to a new progress window, then keeps it updated until the
     * job ends. For a finished job the connection is closed right after the snapshot.
     */
    synchronized void subscribe(SseEmitter emitter) throws IOException {
        emitter.send(SseEmitter.event().name("snapshot").data(view(true)));
        if (finished()) {
            emitter.complete();
            return;
        }
        emitters.add(emitter);
        Runnable remove = () -> unsubscribe(emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(error -> remove.run());
    }

    synchronized void unsubscribe(SseEmitter emitter) {
        emitters.remove(emitter);
    }

    synchronized int subscriberCount() {
        return emitters.size();
    }

    public synchronized JobView view(boolean withLogs) {
        List<StageView> stages = new ArrayList<>();
        for (RecoveryStage stage : RecoveryStage.values()) {
            stages.add(stageView(stage));
        }
        return new JobView(id, fileName, sizeBytes, sha256, profile, decompiler, status,
                createdAt.toEpochMilli(), elapsedMillis(), List.copyOf(stages), archive, result,
                errorMessage, withLogs ? List.copyOf(logs) : List.of(), droppedLogLines);
    }

    private long elapsedMillis() {
        if (startedNanos == 0) {
            return 0;
        }
        long end = finishedNanos == 0 ? System.nanoTime() : finishedNanos;
        return TimeUnit.NANOSECONDS.toMillis(end - startedNanos);
    }

    private StageView stageView(RecoveryStage stage) {
        return new StageView(stage.name(), STAGE_LABELS.get(stage), stageStatuses.get(stage), stageDetails.get(stage));
    }

    /** Sends one event to every open progress window; a window that has gone away is dropped. */
    private void publish(String eventName, Object data) {
        emitters.removeIf(emitter -> {
            try {
                emitter.send(SseEmitter.event().name(eventName).data(data));
                return false;
            } catch (IOException | IllegalStateException gone) {
                return true;
            }
        });
    }
}
