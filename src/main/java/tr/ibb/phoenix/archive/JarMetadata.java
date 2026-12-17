package tr.ibb.phoenix.archive;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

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
        // TreeMap keeps the keys alphabetical, so the JSON report has the same order on every run.
        manifestAttributes = Collections.unmodifiableMap(new TreeMap<>(manifestAttributes));
    }
}
