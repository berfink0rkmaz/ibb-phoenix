package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.JarMetadata;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the dependency versions that the application JAR itself states exactly:
 * the original Maven pom.xml under {@code META-INF/maven/} and the manifest {@code Class-Path}.
 */
@Component
public class DeclaredVersionReader {
    /** Numbers with an optional qualifier: 2.17.1, 31.1-jre, 4.1.100.Final, 1.0.0-SNAPSHOT, 5.0.0-M2. */
    private static final Pattern PLAIN_VERSION = Pattern.compile("\\d+(\\.\\d+)*([.-][A-Za-z]+\\d*)?");
    /**
     * Well-known classifiers written after the version, e.g. "-linux-x86_64". None of them is ever
     * part of a version, so they are always removed. Only these are: a general "drop the last
     * part" rule would also turn guava's 32.1.3-jre into 32.1.3.
     */
    private static final Pattern CLASSIFIER = Pattern.compile(
            "-(?:(?:linux|osx|windows)-(?:x86_64|x86_32|aarch_64|aarch64|ppcle_64|s390_64|riscv64)"
                    + "|sources|javadoc|tests|test-sources)$");
    /**
     * A timestamped snapshot such as 1.0.0-20231201.123456-3. Not supported for now: Maven keeps
     * it in the 1.0.0-SNAPSHOT folder, so checking it under its own name would wrongly say "not found".
     */
    private static final Pattern TIMESTAMPED_SNAPSHOT = Pattern.compile(".*-\\d{8}\\.\\d{6}-\\d+$");

    /** What the JAR declares; every map is empty when the JAR has no pom.xml or Class-Path. */
    public record DeclaredVersions(
            String pomEntry,
            Map<String, String> pomDependencyVersions,
            VersionedCoordinate parent,
            List<VersionedCoordinate> importedBoms,
            Map<String, String> classPathVersions) {

        public DeclaredVersions {
            pomDependencyVersions = Collections.unmodifiableMap(new TreeMap<>(pomDependencyVersions));
            importedBoms = List.copyOf(importedBoms);
            classPathVersions = Collections.unmodifiableMap(new TreeMap<>(classPathVersions));
        }

        static DeclaredVersions none() {
            return new DeclaredVersions(null, Map.of(), null, List.of(), Map.of());
        }
    }

    /**
     * @param metadata the JAR's metadata; its selected pom.properties tells which pom.xml belongs
     *                 to the application when the JAR contains several (shaded JARs)
     */
    public DeclaredVersions read(Path jarPath, JarMetadata metadata) throws IOException {
        Map<String, String> classPath = classPathVersions(
                metadata == null ? null : metadata.manifestAttributes().get("Class-Path"));
        try (JarFile jarFile = new JarFile(jarPath.toFile())) {
            JarEntry pomEntry = applicationPom(jarFile, metadata);
            if (pomEntry == null) {
                return new DeclaredVersions(null, Map.of(), null, List.of(), classPath);
            }
            PomFile pom;
            try (InputStream input = jarFile.getInputStream(pomEntry)) {
                pom = PomFile.parse(input.readAllBytes());
            } catch (IOException exception) {
                // A damaged pom.xml only means this source is unavailable.
                return new DeclaredVersions(null, Map.of(), null, List.of(), classPath);
            }
            // Only this pom's own properties are known here; a version that needs a property from
            // the parent pom stays unresolved and is left to the BOM step instead of being guessed.
            Map<String, String> properties = pom.effectiveProperties(Map.of());
            Map<String, String> versions = new TreeMap<>();
            for (PomFile.Dependency dependency : pom.dependencies()) {
                String version = PomFile.resolve(dependency.version(), properties);
                if (dependency.groupId() != null && dependency.artifactId() != null && version != null) {
                    versions.put(dependency.groupId() + ":" + dependency.artifactId(), version);
                }
            }
            List<VersionedCoordinate> imports = new ArrayList<>();
            for (PomFile.Dependency managed : pom.managedDependencies()) {
                if (managed.isBomImport()) {
                    VersionedCoordinate bom = new VersionedCoordinate(
                            PomFile.resolve(managed.groupId(), properties),
                            PomFile.resolve(managed.artifactId(), properties),
                            PomFile.resolve(managed.version(), properties));
                    if (bom.complete()) {
                        imports.add(bom);
                    }
                }
            }
            VersionedCoordinate parent = pom.parent() != null && pom.parent().complete() ? pom.parent() : null;
            return new DeclaredVersions(pomEntry.getName(), versions, parent, imports, classPath);
        }
    }

    /** The application's original pom.xml as it is stored in the JAR, with its entry name. */
    public record ApplicationPom(String entryName, byte[] bytes) { }

    /**
     * Reads the application's own pom.xml from {@code META-INF/maven/}, the same file that the
     * version step uses. Empty when the JAR has none, or several and none is clearly the application's.
     */
    public Optional<ApplicationPom> readApplicationPom(Path jarPath, JarMetadata metadata) throws IOException {
        try (JarFile jarFile = new JarFile(jarPath.toFile())) {
            JarEntry pomEntry = applicationPom(jarFile, metadata);
            if (pomEntry == null) {
                return Optional.empty();
            }
            try (InputStream input = jarFile.getInputStream(pomEntry)) {
                return Optional.of(new ApplicationPom(pomEntry.getName(), input.readAllBytes()));
            }
        }
    }

    /** The pom.xml next to the selected pom.properties, or the only pom.xml in the JAR. */
    private static JarEntry applicationPom(JarFile jarFile, JarMetadata metadata) {
        if (metadata != null && metadata.pomPropertiesEntry() != null
                && metadata.pomPropertiesEntry().endsWith("/pom.properties")) {
            String sibling = metadata.pomPropertiesEntry()
                    .substring(0, metadata.pomPropertiesEntry().length() - "pom.properties".length()) + "pom.xml";
            JarEntry entry = jarFile.getJarEntry(sibling);
            if (entry != null) {
                return entry;
            }
        }
        List<JarEntry> poms = jarFile.stream()
                .filter(entry -> !entry.isDirectory()
                        && entry.getName().startsWith("META-INF/maven/")
                        && entry.getName().endsWith("/pom.xml"))
                .toList();
        return poms.size() == 1 ? poms.getFirst() : null;
    }

    /**
     * Turns {@code Class-Path: lib/slf4j-api-1.7.36.jar lib/commons-lang3-3.12.0.jar} into
     * artifactId → version. An artifactId listed with two different versions is dropped.
     */
    static Map<String, String> classPathVersions(String classPath) {
        Map<String, String> versions = new TreeMap<>();
        if (classPath == null || classPath.isBlank()) {
            return versions;
        }
        Set<String> ambiguous = new HashSet<>();
        for (String item : classPath.trim().split("\\s+")) {
            String fileName = item.substring(item.lastIndexOf('/') + 1);
            if (!fileName.endsWith(".jar")) {
                continue;
            }
            String[] parts = splitFileName(fileName.substring(0, fileName.length() - ".jar".length()));
            if (parts == null) {
                continue;
            }
            String previous = versions.putIfAbsent(parts[0], parts[1]);
            if (previous != null && !previous.equals(parts[1])) {
                ambiguous.add(parts[0]);
            }
        }
        ambiguous.forEach(versions::remove);
        return versions;
    }

    /**
     * Splits "commons-lang3-3.12.0" into {"commons-lang3", "3.12.0"}: at the first "-" after which
     * the rest is a plain version number. "log4j-1.2-api-2.17.1" therefore becomes
     * {"log4j-1.2-api", "2.17.1"}, not {"log4j", "1.2-api-2.17.1"}. A known classifier
     * ("-linux-x86_64", "-sources") is removed first; "guava-32.1.3-jre" keeps its "-jre".
     * Returns null when no split leaves a plain version, because a wrong version is worse than none.
     */
    static String[] splitFileName(String baseName) {
        if (TIMESTAMPED_SNAPSHOT.matcher(baseName).matches()) {
            return null;
        }
        Matcher classifier = CLASSIFIER.matcher(baseName);
        return splitAtVersion(classifier.find() ? baseName.substring(0, classifier.start()) : baseName);
    }

    private static String[] splitAtVersion(String baseName) {
        for (int index = 1; index < baseName.length() - 1; index++) {
            if (baseName.charAt(index) == '-' && PLAIN_VERSION.matcher(baseName.substring(index + 1)).matches()) {
                return new String[] {baseName.substring(0, index), baseName.substring(index + 1)};
            }
        }
        return null;
    }
}
