package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.JarMetadata;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Fills in the version of libraries that were recognized only from their package names, so
 * that they can be checked in Artifactory and written to pom.xml. Nothing is guessed:
 *
 * <ol>
 *   <li>Exact versions the JAR itself states: its original pom.xml and its manifest Class-Path.</li>
 *   <li>Otherwise the version a BOM gives. BOMs are chosen from versions that are already
 *       exact: the application's parent pom, BOMs its pom.xml imports, and the BOM of a known
 *       library (spring-core 5.3.31 → spring-framework-bom 5.3.31). Such a BOM is used only if
 *       it really lists that library with that version.</li>
 *   <li>Otherwise the library keeps no version and the report says so. When BOMs disagree, the
 *       library also keeps no version.</li>
 * </ol>
 */
@Component
public class LibraryVersionResolver {
    static final String SOURCE_POM_PROPERTIES = "pom.properties";
    static final String SOURCE_NESTED_JAR = "JAR manifest'i veya dosya adı";
    static final String SOURCE_APPLICATION_POM = "uygulamanın pom.xml dosyası";
    static final String SOURCE_CLASS_PATH = "MANIFEST.MF Class-Path";

    /** Libraries whose exact version identifies the BOM of their family. */
    private static final Map<String, String> BOM_OF_LIBRARY = Map.of(
            "org.springframework.boot:spring-boot", "org.springframework.boot:spring-boot-dependencies",
            "org.springframework:spring-core", "org.springframework:spring-framework-bom",
            "com.fasterxml.jackson.core:jackson-databind", "com.fasterxml.jackson:jackson-bom",
            "org.apache.logging.log4j:log4j-api", "org.apache.logging.log4j:log4j-bom");

    private final DeclaredVersionReader declaredVersionReader;
    private final BomCatalog bomCatalog;
    private final MavenArtifactRepositoryVerifier repositoryVerifier;

    public LibraryVersionResolver(
            DeclaredVersionReader declaredVersionReader,
            BomCatalog bomCatalog,
            MavenArtifactRepositoryVerifier repositoryVerifier) {
        this.declaredVersionReader = declaredVersionReader;
        this.bomCatalog = bomCatalog;
        this.repositoryVerifier = repositoryVerifier;
    }

    /** True when the version came from outside the library's own JAR, so the report should show where. */
    static boolean versionCompletedByResolver(LibraryCatalogEntry entry) {
        String source = entry.versionSource();
        return source != null && !SOURCE_POM_PROPERTIES.equals(source) && !SOURCE_NESTED_JAR.equals(source);
    }

    /** Returns the catalog with versions filled in where an exact source or a BOM provides one. */
    public List<LibraryCatalogEntry> complete(
            Path jarPath, JarMetadata metadata, List<LibraryCatalogEntry> catalog) throws IOException {
        if (catalog.stream().noneMatch(LibraryVersionResolver::needsVersion)) {
            // No network access at all when there is nothing to complete.
            return catalog;
        }
        DeclaredVersionReader.DeclaredVersions declared = declaredVersionReader.read(jarPath, metadata);

        Map<String, Resolution> resolutions = new LinkedHashMap<>();
        for (LibraryCatalogEntry entry : catalog) {
            if (!needsVersion(entry)) {
                continue;
            }
            String version = declared.pomDependencyVersions().get(key(entry));
            if (version != null) {
                resolutions.put(key(entry), Resolution.found(version, SOURCE_APPLICATION_POM));
                continue;
            }
            version = declared.classPathVersions().get(entry.artifactId());
            if (version != null) {
                resolutions.put(key(entry), Resolution.found(version, SOURCE_CLASS_PATH));
            }
        }

        boolean bomNeeded = catalog.stream()
                .anyMatch(entry -> needsVersion(entry) && !resolutions.containsKey(key(entry)));
        if (bomNeeded) {
            List<BomCatalog.Anchor> anchors = anchors(declared, catalog, resolutions);
            BomCatalog.ManagedVersions managed = anchors.isEmpty()
                    ? new BomCatalog.ManagedVersions(Map.of(), List.of())
                    : bomCatalog.load(anchors);
            for (LibraryCatalogEntry entry : catalog) {
                if (!needsVersion(entry) || resolutions.containsKey(key(entry))) {
                    continue;
                }
                Map<String, String> versions = managed.versions().getOrDefault(key(entry), Map.of());
                if (versions.size() == 1) {
                    var only = versions.entrySet().iterator().next();
                    resolutions.put(key(entry), Resolution.found(only.getKey(), only.getValue()));
                } else if (versions.size() > 1) {
                    resolutions.put(key(entry), Resolution.unresolved("BOM'lar farklı sürümler veriyor: "
                            + versions.entrySet().stream()
                                    .map(item -> item.getKey() + " (" + item.getValue() + ")")
                                    .collect(Collectors.joining(", "))));
                } else {
                    resolutions.put(key(entry), Resolution.unresolved(notFoundReason(anchors, managed)));
                }
            }
        }

        List<LibraryCatalogEntry> result = new ArrayList<>();
        for (LibraryCatalogEntry entry : catalog) {
            Resolution resolution = needsVersion(entry) ? resolutions.get(key(entry)) : null;
            result.add(resolution == null ? entry : apply(entry, resolution));
        }
        return List.copyOf(result);
    }

    private LibraryCatalogEntry apply(LibraryCatalogEntry entry, Resolution resolution) {
        if (resolution.version() == null) {
            String detail = entry.detail() == null ? resolution.note() : entry.detail() + "; " + resolution.note();
            return new LibraryCatalogEntry(entry.groupId(), entry.artifactId(), entry.version(),
                    entry.jarEntries(), entry.classPackages(), entry.artifactPresence(),
                    entry.checkedUrls(), detail, entry.versionSource());
        }
        // A completed version is checked in Artifactory like any other before it reaches pom.xml.
        ArtifactVerificationResult check = repositoryVerifier.check(
                new NestedLibraryMetadata(null, entry.groupId(), entry.artifactId(), resolution.version(), null,
                        entry.classPackages()),
                new LibraryCoordinate(entry.groupId(), entry.artifactId()));
        return new LibraryCatalogEntry(entry.groupId(), entry.artifactId(), resolution.version(),
                entry.jarEntries(), entry.classPackages(), check.presence(),
                check.checkedUrl() == null ? List.of() : List.of(check.checkedUrl()),
                check.detail(), resolution.source());
    }

    /** The BOMs worth reading, each named after the exact version that selected it. */
    private static List<BomCatalog.Anchor> anchors(
            DeclaredVersionReader.DeclaredVersions declared,
            List<LibraryCatalogEntry> catalog,
            Map<String, Resolution> exactResolutions) {
        Map<String, BomCatalog.Anchor> anchors = new LinkedHashMap<>();
        if (declared.parent() != null) {
            // Like Maven itself: the parent pom's dependencyManagement, inherited through its own parents.
            anchors.put(declared.parent().gav(), new BomCatalog.Anchor(declared.parent(), true,
                    "uygulamanın parent pom'u " + declared.parent().gav()));
        }
        for (VersionedCoordinate bom : declared.importedBoms()) {
            anchors.putIfAbsent(bom.gav(), new BomCatalog.Anchor(bom, false,
                    "uygulamanın pom.xml'inin import ettiği BOM " + bom.gav()));
        }
        Map<String, String> exactVersions = new LinkedHashMap<>();
        for (LibraryCatalogEntry entry : catalog) {
            if (hasText(entry.groupId()) && hasText(entry.artifactId()) && hasText(entry.version())) {
                exactVersions.putIfAbsent(key(entry), entry.version());
            }
        }
        declared.pomDependencyVersions().forEach(exactVersions::putIfAbsent);
        exactResolutions.forEach((key, resolution) -> {
            if (resolution.version() != null) {
                exactVersions.putIfAbsent(key, resolution.version());
            }
        });
        exactVersions.forEach((library, version) -> {
            String bom = BOM_OF_LIBRARY.get(library);
            if (bom != null) {
                String[] parts = bom.split(":");
                VersionedCoordinate coordinate = new VersionedCoordinate(parts[0], parts[1], version);
                String[] libraryParts = library.split(":");
                anchors.putIfAbsent(coordinate.gav(), new BomCatalog.Anchor(coordinate, false,
                        "BOM " + coordinate.gav() + " (" + library + ":" + version + "'den)",
                        new VersionedCoordinate(libraryParts[0], libraryParts[1], version)));
            }
        });
        return List.copyOf(anchors.values());
    }

    private static String notFoundReason(List<BomCatalog.Anchor> anchors, BomCatalog.ManagedVersions managed) {
        String reason = anchors.isEmpty()
                ? "uygulamanın pom.xml'inde ve Class-Path'te yok; BOM seçmek için kesin bir sürüm de yok"
                : "uygulamanın pom.xml'inde, Class-Path'te ve okunan BOM'larda yok";
        return managed.failures().isEmpty()
                ? reason
                : reason + " (okunamayan BOM: " + String.join(", ", managed.failures()) + ")";
    }

    /** A library recognized only from its packages: coordinate known, version and JAR file missing. */
    private static boolean needsVersion(LibraryCatalogEntry entry) {
        return hasText(entry.groupId()) && hasText(entry.artifactId())
                && !hasText(entry.version()) && entry.jarEntries().isEmpty();
    }

    private static String key(LibraryCatalogEntry entry) {
        return entry.groupId() + ":" + entry.artifactId();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record Resolution(String version, String source, String note) {
        static Resolution found(String version, String source) {
            return new Resolution(version, source, null);
        }

        static Resolution unresolved(String note) {
            return new Resolution(null, null, note);
        }
    }
}
