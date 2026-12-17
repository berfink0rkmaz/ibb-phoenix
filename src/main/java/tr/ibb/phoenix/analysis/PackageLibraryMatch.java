package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Records one independent package-name match to a Maven artifact. */
public record PackageLibraryMatch(String packageName, String groupId, String artifactId) {
    /** Returns the versionless Maven coordinate found from this package. */
    @JsonProperty("gav")
    public String gav() {
        return groupId + ":" + artifactId;
    }

    /** Returns the coordinate in the form used by repository lookups. */
    public LibraryCoordinate coordinate() {
        return new LibraryCoordinate(groupId, artifactId);
    }
}
