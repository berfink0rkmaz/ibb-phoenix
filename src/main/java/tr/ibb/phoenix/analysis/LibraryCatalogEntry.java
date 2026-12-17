package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** One unique library in the merged dependency list. */
public record LibraryCatalogEntry(
        String groupId,
        String artifactId,
        String version,
        List<String> jarEntries,
        List<String> classPackages,
        ArtifactPresence artifactPresence,
        List<String> checkedUrls,
        String detail) {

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
