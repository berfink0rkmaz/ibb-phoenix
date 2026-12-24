package tr.ibb.phoenix.web;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** The JSON shapes the web studio receives about a job (over SSE and from the REST endpoints). */
public final class WebJobViews {
    private WebJobViews() {
    }

    /** Everything the progress window needs to draw a job from scratch. */
    public record JobView(
            String id,
            String fileName,
            long sizeBytes,
            String sha256,
            WebJobProfile profile,
            String decompiler,
            WebJob.Status status,
            long createdAtEpochMillis,
            long elapsedMillis,
            List<StageView> stages,
            ArchiveSummary archive,
            JobResult result,
            String errorMessage,
            List<String> logs,
            int droppedLogLines) {
    }

    public record StageView(String key, String label, WebJob.StageStatus status, String detail) {
    }

    /**
     * Quick facts about the archive, shown at the top of the progress window.
     *
     * @param applicationClasses top-level classes written by the application's developers
     * @param loaderClasses      Spring Boot launcher classes left out of the recovered project
     */
    public record ArchiveSummary(String archiveType, int applicationClasses, int loaderClasses) {
    }

    /** Compilation outcome of a finished FULL job. */
    public record JobResult(int compiledClasses, int totalClasses, String buildStatus) {
        /** Share of classes that compiled, 0 to 100; 0 when the JAR had no classes. */
        @JsonProperty("successRate")
        public int successRate() {
            return totalClasses == 0 ? 0 : Math.round(100f * compiledClasses / totalClasses);
        }
    }

    /** One line in the "recent projects" card. */
    public record RecentJob(
            String id,
            String fileName,
            String startedAt,
            WebJobProfile profile,
            String decompiler,
            WebJob.Status status,
            Integer successRate,
            String compiledText) {

        public boolean finished() {
            return status == WebJob.Status.SUCCEEDED || status == WebJob.Status.FAILED;
        }
    }
}
