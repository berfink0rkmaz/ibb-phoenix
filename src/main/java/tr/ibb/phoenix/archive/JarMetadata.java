package tr.ibb.phoenix.archive;

import java.util.Map;

/**
 * Stores Maven coordinates and manifest attributes read from a JAR.
 */
public record JarMetadata(
        String jarName,
        String groupId,
        String artifactId,
        String version,
        String pomPropertiesEntry,
        Map<String, String> manifestAttributes) {

    public JarMetadata {
        manifestAttributes = Map.copyOf(manifestAttributes);
    }
}
