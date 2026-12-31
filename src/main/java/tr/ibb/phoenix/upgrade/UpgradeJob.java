package tr.ibb.phoenix.upgrade;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/**
 * One Java version conversion of one project. The project is kept twice in the work folder:
 * {@code before/} is never changed, {@code after/} is where the rules work.
 */
public final class UpgradeJob {
    private final String id;
    private final String projectName;
    private final String recoveryJobId;
    private final Path workDirectory;
    private final Instant createdAt;
    private final Clock clock;

    private SourceRelease detectedJavaVersion = SourceRelease.notFound("Kaynak sürüm henüz okunmadı");
    private UpgradeState state = UpgradeState.NONE;
    private java.util.List<UpgradeNote> appliedNotes = java.util.List.of();
    private java.util.List<UpgradeNote> manualReviewNotes = java.util.List.of();
    private Integer sourceJavaVersion;
    private Integer targetJavaVersion;
    private String error;
    private Instant finishedAt;

    /**
     * @param projectName   shown to the user, such as the uploaded file's or recovered JAR's name
     * @param recoveryJobId the recovery job the project came from; null for an uploaded project
     */
    UpgradeJob(String id, String projectName, String recoveryJobId, Path workDirectory, Clock clock) {
        this.id = Objects.requireNonNull(id);
        this.projectName = Objects.requireNonNull(projectName);
        this.recoveryJobId = recoveryJobId;
        this.workDirectory = Objects.requireNonNull(workDirectory);
        this.clock = Objects.requireNonNull(clock);
        this.createdAt = clock.instant();
    }

    public String id() {
        return id;
    }

    public String projectName() {
        return projectName;
    }

    /** The recovery job the project came from, or null for an uploaded project. */
    public String recoveryJobId() {
        return recoveryJobId;
    }

    public Path workDirectory() {
        return workDirectory;
    }

    /** The project as it was given; never changed. */
    public Path beforeDirectory() {
        return workDirectory.resolve("before");
    }

    /** The copy the conversion rules change. */
    public Path afterDirectory() {
        return workDirectory.resolve("after");
    }

    public Instant createdAt() {
        return createdAt;
    }

    /**
     * The Java version read from the project's pom.xml when the job was created. The user may
     * start the conversion from another version; that one is {@link #sourceJavaVersion()}.
     */
    public synchronized SourceRelease detectedJavaVersion() {
        return detectedJavaVersion;
    }

    synchronized void detectedJavaVersion(SourceRelease detected) {
        this.detectedJavaVersion = java.util.Objects.requireNonNull(detected);
    }

    public synchronized UpgradeState state() {
        return state;
    }

    /** The Java version the conversion starts from, as chosen when it was started; null until then. */
    public synchronized Integer sourceJavaVersion() {
        return sourceJavaVersion;
    }

    /** The Java version the conversion ends at; null until the conversion is started. */
    public synchronized Integer targetJavaVersion() {
        return targetJavaVersion;
    }

    /** Why the conversion failed; null unless the state is FAILED. */
    public synchronized String error() {
        return error;
    }

    /** When the conversion became READY or FAILED; null before that. */
    public synchronized Instant finishedAt() {
        return finishedAt;
    }

    /**
     * What the rules changed and why (which step and rule), the context the before/after diff
     * cannot show; kept also when the conversion failed. Which files changed comes from the diff,
     * which steps ran from {@link UpgradePlanner#plan}.
     */
    public synchronized java.util.List<UpgradeNote> appliedNotes() {
        return appliedNotes;
    }

    /**
     * What a developer must check by hand, such as warnings and files that could not be read; these
     * leave no trace in the diff. Kept also when the conversion failed.
     */
    public synchronized java.util.List<UpgradeNote> manualReviewNotes() {
        return manualReviewNotes;
    }

    synchronized void record(java.util.List<UpgradeNote> applied, java.util.List<UpgradeNote> manualReview) {
        appliedNotes = java.util.List.copyOf(applied);
        manualReviewNotes = java.util.List.copyOf(manualReview);
    }

    /** NONE → RUNNING. A job is converted once; a new conversion needs a new job. */
    public synchronized void start(int sourceJavaVersion, int targetJavaVersion) {
        requireState(UpgradeState.NONE, "başlatılamaz");
        this.sourceJavaVersion = sourceJavaVersion;
        this.targetJavaVersion = targetJavaVersion;
        state = UpgradeState.RUNNING;
    }

    /** RUNNING → READY. */
    public synchronized void succeed() {
        requireState(UpgradeState.RUNNING, "tamamlanamaz");
        state = UpgradeState.READY;
        finishedAt = clock.instant();
    }

    /** RUNNING → FAILED. */
    public synchronized void fail(String message) {
        requireState(UpgradeState.RUNNING, "hatalı bitirilemez");
        state = UpgradeState.FAILED;
        error = message == null || message.isBlank() ? "Bilinmeyen hata" : message;
        finishedAt = clock.instant();
    }

    private void requireState(UpgradeState expected, String action) {
        if (state != expected) {
            throw new IllegalStateException("Dönüşüm işi " + state + " durumunda; " + action);
        }
    }
}
