package tr.ibb.phoenix.analysis;

/**
 * Receives progress from {@link RecoveredProjectGenerator} while a recovery runs, for example to
 * show it live in the web studio. Every method does nothing by default.
 */
public interface RecoveryListener {
    /** A listener that ignores everything; used by the CLI and the REST endpoints. */
    RecoveryListener NONE = new RecoveryListener() {
    };

    default void stageStarted(RecoveryStage stage) {
    }

    /** @param detail a short Turkish summary of what the stage produced */
    default void stageFinished(RecoveryStage stage, String detail) {
    }

    /**
     * The stage ran to its end but its outcome was not successful, for example Maven reported
     * compile errors. The recovery itself goes on.
     */
    default void stageFailed(RecoveryStage stage, String detail) {
    }

    /** One console line, such as a line of Maven output. */
    default void log(String line) {
    }
}
