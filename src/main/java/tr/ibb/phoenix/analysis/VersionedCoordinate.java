package tr.ibb.phoenix.analysis;

/** A Maven artifact with its version, e.g. {@code org.springframework.boot:spring-boot-dependencies:2.7.18}. */
public record VersionedCoordinate(String groupId, String artifactId, String version) {
    public String gav() {
        return groupId + ":" + artifactId + ":" + version;
    }

    /** True when all three parts are present and contain no unresolved {@code ${...}} property. */
    boolean complete() {
        return usable(groupId) && usable(artifactId) && usable(version);
    }

    private static boolean usable(String value) {
        return value != null && !value.isBlank() && !value.contains("${");
    }
}
