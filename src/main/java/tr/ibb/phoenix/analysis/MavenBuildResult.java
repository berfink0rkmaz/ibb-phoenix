package tr.ibb.phoenix.analysis;

import java.util.List;

/**
 * Holds the outcome, duration and captured console output of a Maven build.
 * {@code buildJdk} says which JDK compiled the project, or is {@code null} when not known.
 */
public record MavenBuildResult(
        MavenBuildStatus status,
        Integer exitCode,
        long elapsedMillis,
        String output,
        List<MavenCompilationError> compilationErrors,
        String buildJdk) {
    /** Creates a result that does not say which JDK compiled the project. */
    public MavenBuildResult(MavenBuildStatus status, Integer exitCode, long elapsedMillis, String output,
            List<MavenCompilationError> compilationErrors) {
        this(status, exitCode, elapsedMillis, output, compilationErrors, null);
    }

    /** Keeps the simple result constructor for callers that do not have compiler diagnostics. */
    public MavenBuildResult(MavenBuildStatus status, Integer exitCode, long elapsedMillis, String output) {
        this(status, exitCode, elapsedMillis, output, List.of());
    }

    public MavenBuildResult {
        compilationErrors = List.copyOf(compilationErrors);
    }

    /** Returns whether Maven completed successfully. */
    public boolean successful() {
        return status == MavenBuildStatus.SUCCESS;
    }
}
