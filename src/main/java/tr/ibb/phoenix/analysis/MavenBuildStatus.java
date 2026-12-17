package tr.ibb.phoenix.analysis;

/** Describes how Maven's clean compile command finished. */
public enum MavenBuildStatus {
    SUCCESS,
    FAILED,
    TIMED_OUT,
    START_FAILED
}
