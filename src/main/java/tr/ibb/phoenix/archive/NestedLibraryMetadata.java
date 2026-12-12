package tr.ibb.phoenix.archive;

import java.util.List;

/**
 * Stores a nested library’s coordinates and package names for later matching.
 */
public record NestedLibraryMetadata(
        String jarEntry,
        String groupId,
        String artifactId,
        String version,
        String pomPropertiesEntry,
        List<String> classPackages) {
    public NestedLibraryMetadata {
        classPackages = List.copyOf(classPackages);
    }
}
