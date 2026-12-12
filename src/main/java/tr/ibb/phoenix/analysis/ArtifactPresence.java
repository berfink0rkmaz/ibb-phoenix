package tr.ibb.phoenix.analysis;

/**
 * Describes whether a repository check confirmed an artifact, its absence or neither.
 */
public enum ArtifactPresence {
    FOUND,
    NOT_FOUND,
    UNKNOWN
}
