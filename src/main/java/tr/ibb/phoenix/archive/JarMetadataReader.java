package tr.ibb.phoenix.archive;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Reads Maven pom.properties and manifest attributes from a JAR.
 */
@Component
public class JarMetadataReader {
    /** Prefers Maven coordinates and uses manifest values as fallbacks. */
    public JarMetadata read(Path jarPath) throws IOException {
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            throw new IOException("JAR file does not exist: " + jarPath);
        }

        try (JarFile jarFile = new JarFile(jarPath.toFile())) {
            Manifest manifest = jarFile.getManifest();
            Map<String, String> manifestAttributes = readManifestAttributes(manifest);
            String implementationTitle = manifestAttributes.get("Implementation-Title");
            String implementationVersion = manifestAttributes.get("Implementation-Version");

            List<PropertiesEntry> candidates = readPomProperties(jarFile);
            // Shaded JARs can contain several pom.properties files; prefer their own artifact.
            PropertiesEntry selected = selectPomProperties(
                    candidates, implementationTitle, jarPath.getFileName().toString());

            String groupId = selected == null ? null : selected.properties().getProperty("groupId");
            String artifactId = selected == null ? implementationTitle
                    : selected.properties().getProperty("artifactId", implementationTitle);
            String version = selected == null ? implementationVersion
                    : selected.properties().getProperty("version", implementationVersion);

            return new JarMetadata(
                    jarPath.getFileName().toString(),
                    groupId,
                    artifactId,
                    version,
                    selected == null ? null : selected.entryName(),
                    manifestAttributes);
        }
    }

    private static Map<String, String> readManifestAttributes(Manifest manifest) {
        Map<String, String> values = new TreeMap<>();
        if (manifest == null) {
            return values;
        }

        Attributes attributes = manifest.getMainAttributes();
        for (Map.Entry<Object, Object> entry : attributes.entrySet()) {
            values.put(entry.getKey().toString(), entry.getValue().toString());
        }
        return values;
    }

    private static List<PropertiesEntry> readPomProperties(JarFile jarFile) throws IOException {
        List<PropertiesEntry> entries = new ArrayList<>();
        Enumeration<JarEntry> jarEntries = jarFile.entries();
        while (jarEntries.hasMoreElements()) {
            JarEntry entry = jarEntries.nextElement();
            String name = entry.getName();
            if (entry.isDirectory()
                    || !name.startsWith("META-INF/maven/")
                    || !name.endsWith("/pom.properties")) {
                continue;
            }

            Properties properties = new Properties();
            try (InputStream input = jarFile.getInputStream(entry)) {
                properties.load(input);
            }
            entries.add(new PropertiesEntry(name, properties));
        }
        entries.sort(Comparator.comparing(PropertiesEntry::entryName));
        return entries;
    }

    /**
     * Picks the JAR's own pom.properties. A shaded JAR may also contain the pom.properties of
     * libraries copied into it, so with several candidates only a clear match is accepted:
     * the manifest title, or else the JAR file name. Otherwise nothing is chosen, because an
     * empty coordinate is better than reporting the JAR as one of its libraries.
     */
    static PropertiesEntry selectPomProperties(
            List<PropertiesEntry> candidates,
            String implementationTitle,
            String jarFileName) {
        if (candidates.isEmpty()) {
            return null;
        }
        if (candidates.size() == 1) {
            return candidates.getFirst();
        }
        PropertiesEntry byTitle = single(candidates, candidate ->
                implementationTitle != null
                        && implementationTitle.equals(candidate.properties().getProperty("artifactId")));
        if (byTitle != null) {
            return byTitle;
        }
        String jarBaseName = jarFileName != null && jarFileName.endsWith(".jar")
                ? jarFileName.substring(0, jarFileName.length() - 4) : jarFileName;
        return single(candidates, candidate -> {
            String artifactId = candidate.properties().getProperty("artifactId");
            String version = candidate.properties().getProperty("version");
            return artifactId != null && jarBaseName != null
                    && (jarBaseName.equals(artifactId) || jarBaseName.equals(artifactId + "-" + version));
        });
    }

    /** Returns the only candidate that matches, or null when none or several match. */
    private static PropertiesEntry single(
            List<PropertiesEntry> candidates, java.util.function.Predicate<PropertiesEntry> matches) {
        List<PropertiesEntry> found = candidates.stream().filter(matches).toList();
        return found.size() == 1 ? found.getFirst() : null;
    }

    record PropertiesEntry(String entryName, Properties properties) {
    }
}
