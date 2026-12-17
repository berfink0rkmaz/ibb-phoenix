package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.util.Comparator;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Resolves Maven coordinates from embedded metadata or recognized package names.
 */
@Component
public class KnownLibraryCoordinateMapper {
    private static final List<PackageMapping> MAPPINGS = List.of(
            mapping("org.springframework.boot.autoconfigure", "org.springframework.boot", "spring-boot-autoconfigure"),
            mapping("org.springframework.boot", "org.springframework.boot", "spring-boot"),
            mapping("org.springframework.web.servlet", "org.springframework", "spring-webmvc"),
            mapping("org.springframework.web", "org.springframework", "spring-web"),
            mapping("org.springframework.context", "org.springframework", "spring-context"),
            mapping("org.springframework.beans", "org.springframework", "spring-beans"),
            mapping("org.springframework.core", "org.springframework", "spring-core"),
            mapping("org.springframework.expression", "org.springframework", "spring-expression"),
            mapping("org.springframework.aop", "org.springframework", "spring-aop"),
            mapping("com.fasterxml.jackson.databind", "com.fasterxml.jackson.core", "jackson-databind"),
            mapping("com.fasterxml.jackson.annotation", "com.fasterxml.jackson.core", "jackson-annotations"),
            mapping("com.fasterxml.jackson.core", "com.fasterxml.jackson.core", "jackson-core"),
            mapping("org.slf4j", "org.slf4j", "slf4j-api"),
            mapping("ch.qos.logback.classic", "ch.qos.logback", "logback-classic"),
            mapping("ch.qos.logback.core", "ch.qos.logback", "logback-core"),
            mapping("org.yaml.snakeyaml", "org.yaml", "snakeyaml"),
            mapping("org.apache.logging.log4j", "org.apache.logging.log4j", "log4j-api")
    ).stream().sorted(Comparator
            // The most specific package prefix must win.
            .comparingInt((PackageMapping item) -> item.packagePrefix().length())
            .reversed())
            .toList();

    /** Returns the most specific known Maven match for a package, if available. */
    public Optional<LibraryCoordinate> findByPackageName(String packageName) {
        if (packageName == null || packageName.isBlank()) {
            return Optional.empty();
        }
        return MAPPINGS.stream()
                .filter(mapping -> packageName.equals(mapping.packagePrefix())
                        || packageName.startsWith(mapping.packagePrefix() + "."))
                .findFirst()
                .map(PackageMapping::coordinate);
    }

    /** Maps package names to an independent, sorted list of known Maven coordinates. */
    public List<PackageLibraryMatch> mapPackages(Collection<String> packageNames) {
        if (packageNames == null) {
            return List.of();
        }
        return packageNames.stream()
                .filter(packageName -> packageName != null && !packageName.isBlank())
                .distinct()
                .map(packageName -> findByPackageName(packageName)
                        .map(coordinate -> new PackageLibraryMatch(
                                packageName, coordinate.groupId(), coordinate.artifactId())))
                .flatMap(Optional::stream)
                .sorted(Comparator.comparing(PackageLibraryMatch::packageName)
                        .thenComparing(PackageLibraryMatch::gav))
                .toList();
    }

    /** Resolves coordinates from embedded Maven metadata or this package mapping table. */
    public Optional<LibraryCoordinate> findForLibrary(NestedLibraryMetadata library) {
        if (library == null) {
            return Optional.empty();
        }
        if (library.groupId() != null && !library.groupId().isBlank()
                && library.artifactId() != null && !library.artifactId().isBlank()) {
            return Optional.of(new LibraryCoordinate(library.groupId(), library.artifactId()));
        }

        List<LibraryCoordinate> matches = library.classPackages().stream()
                .map(this::findByPackageName)
                .flatMap(Optional::stream)
                .distinct()
                .toList();
        Optional<LibraryCoordinate> artifactMatch = matches.stream()
                .filter(candidate -> candidate.artifactId().equals(library.artifactId()))
                .findFirst();
        if (artifactMatch.isPresent()) {
            return artifactMatch;
        }
        if (library.artifactId() == null || library.artifactId().isBlank()) {
            return matches.stream().findFirst();
        }
        return Optional.empty();
    }

    public int mappingCount() {
        return MAPPINGS.size();
    }

    private static PackageMapping mapping(String prefix, String groupId, String artifactId) {
        return new PackageMapping(prefix, new LibraryCoordinate(groupId, artifactId));
    }

    private record PackageMapping(String packagePrefix, LibraryCoordinate coordinate) {
    }
}
