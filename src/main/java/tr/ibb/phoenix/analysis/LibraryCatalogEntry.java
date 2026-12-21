package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * One unique library in the merged dependency list.
 *
 * @param versionSource where the version came from (for example "pom.properties" or a BOM);
 *                      null when the version is unknown
 */
public record LibraryCatalogEntry(
        String groupId,
        String artifactId,
        String version,
        List<String> jarEntries,
        List<String> classPackages,
        ArtifactPresence artifactPresence,
        List<String> checkedUrls,
        String detail,
        String versionSource) {

    /** Creates an entry whose version source is not recorded. */
    public LibraryCatalogEntry(
            String groupId, String artifactId, String version, List<String> jarEntries,
            List<String> classPackages, ArtifactPresence artifactPresence, List<String> checkedUrls,
            String detail) {
        this(groupId, artifactId, version, jarEntries, classPackages, artifactPresence, checkedUrls, detail, null);
    }

    public LibraryCatalogEntry {
        jarEntries = List.copyOf(jarEntries);
        classPackages = List.copyOf(classPackages);
        checkedUrls = List.copyOf(checkedUrls);
    }

    /** A readable coordinate string; the version is omitted when it is unknown. */
    @JsonProperty("gav")
    public String gav() {
        if (groupId == null || groupId.isBlank() || artifactId == null || artifactId.isBlank()) {
            return null;
        }
        return version == null || version.isBlank()
                ? groupId + ":" + artifactId
                : groupId + ":" + artifactId + ":" + version;
    }

    /** Returns the Turkish label used in generated dependency reports. */
    @JsonProperty("statusLabel")
    public String statusLabel() {
        return switch (artifactPresence) {
            case FOUND -> "bulundu";
            case NOT_FOUND -> "bulunamadı";
            case UNKNOWN -> "belirsiz";
        };
    }
}
