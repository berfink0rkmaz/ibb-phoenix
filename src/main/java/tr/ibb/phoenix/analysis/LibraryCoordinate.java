package tr.ibb.phoenix.analysis;

/**
 * Identifies a Maven artifact; the version is stored separately.
 */
public record LibraryCoordinate(String groupId, String artifactId) {
    public String gav() {
        return groupId + ":" + artifactId;
    }
}
