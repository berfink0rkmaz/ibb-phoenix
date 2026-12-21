package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Merges nested-JAR metadata, package matches and repository check results. */
@Component
public class LibraryListMerger {
    private final KnownLibraryCoordinateMapper coordinateMapper;

    public LibraryListMerger(KnownLibraryCoordinateMapper coordinateMapper) {
        this.coordinateMapper = coordinateMapper;
    }

    /** Deduplicates versioned libraries by GAV and keeps unresolved status unknown. */
    public List<LibraryCatalogEntry> merge(
            Collection<NestedLibraryMetadata> libraries,
            Collection<ArtifactVerificationResult> verificationResults) {
        return merge(libraries, List.of(), verificationResults);
    }

    /** Merges metadata and package-derived candidates, then applies repository results. */
    public List<LibraryCatalogEntry> merge(
            Collection<NestedLibraryMetadata> libraries,
            Collection<PackageLibraryMatch> packageMatches,
            Collection<ArtifactVerificationResult> verificationResults) {
        Objects.requireNonNull(libraries, "libraries must not be null");
        Objects.requireNonNull(packageMatches, "packageMatches must not be null");
        Objects.requireNonNull(verificationResults, "verificationResults must not be null");

        Map<MergeKey, LibraryAccumulator> merged = new LinkedHashMap<>();
        for (NestedLibraryMetadata library : libraries) {
            var coordinate = coordinateMapper.findForLibrary(library).orElse(null);
            String groupId = coordinate == null ? library.groupId() : coordinate.groupId();
            String artifactId = coordinate == null ? library.artifactId() : coordinate.artifactId();
            boolean completeKey = coordinate != null && hasText(library.version());
            // Without a complete GAV, retain each archive entry instead of risking a false merge.
            MergeKey key = completeKey
                    ? new MergeKey(groupId, artifactId, library.version(), null)
                    : new MergeKey(groupId, artifactId, library.version(), library.jarEntry());
            LibraryAccumulator accumulator = merged.computeIfAbsent(
                    key, ignored -> new LibraryAccumulator(groupId, artifactId, library.version()));
            accumulator.add(library);
        }

        for (PackageLibraryMatch match : packageMatches) {
            List<LibraryAccumulator> coordinateMatches = merged.entrySet().stream()
                    .filter(item -> Objects.equals(item.getKey().groupId(), match.groupId())
                            && Objects.equals(item.getKey().artifactId(), match.artifactId()))
                    .map(Map.Entry::getValue)
                    .toList();
            if (coordinateMatches.isEmpty()) {
                MergeKey key = new MergeKey(match.groupId(), match.artifactId(), null, null);
                merged.computeIfAbsent(key, ignored -> new LibraryAccumulator(
                        match.groupId(), match.artifactId(), null)).addPackageMatch(match);
            } else {
                coordinateMatches.forEach(accumulator -> accumulator.addPackageMatch(match));
            }
        }

        Map<VerificationKey, List<ArtifactVerificationResult>> checks = indexChecks(verificationResults);
        List<LibraryCatalogEntry> result = new ArrayList<>();
        for (Map.Entry<MergeKey, LibraryAccumulator> item : merged.entrySet()) {
            LibraryAccumulator library = item.getValue();
            List<ArtifactVerificationResult> matchingChecks = item.getKey().completeKey()
                    ? checks.getOrDefault(
                            new VerificationKey(library.groupId, library.artifactId, library.version), List.of())
                    : List.of();
            result.add(library.toEntry(matchingChecks));
        }
        result.sort(Comparator
                .comparing(LibraryCatalogEntry::groupId, Comparator.nullsLast(String::compareTo))
                .thenComparing(LibraryCatalogEntry::artifactId, Comparator.nullsLast(String::compareTo))
                .thenComparing(LibraryCatalogEntry::version, Comparator.nullsLast(String::compareTo))
                .thenComparing(entry -> entry.jarEntries().isEmpty()
                        ? entry.classPackages().getFirst() : entry.jarEntries().getFirst()));
        return List.copyOf(result);
    }

    private static Map<VerificationKey, List<ArtifactVerificationResult>> indexChecks(
            Collection<ArtifactVerificationResult> verificationResults) {
        Map<VerificationKey, List<ArtifactVerificationResult>> checks = new LinkedHashMap<>();
        for (ArtifactVerificationResult check : verificationResults) {
            if (check.coordinate() == null || !hasText(check.library().version())) {
                continue;
            }
            VerificationKey key = new VerificationKey(
                    check.coordinate().groupId(), check.coordinate().artifactId(), check.library().version());
            checks.computeIfAbsent(key, ignored -> new ArrayList<>()).add(check);
        }
        return checks;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private record MergeKey(String groupId, String artifactId, String version, String fallbackJarEntry) {
        private boolean completeKey() {
            return fallbackJarEntry == null && hasText(version);
        }
    }

    private record VerificationKey(String groupId, String artifactId, String version) {
    }

    private static final class LibraryAccumulator {
        private final String groupId;
        private final String artifactId;
        private final String version;
        private final LinkedHashSet<String> jarEntries = new LinkedHashSet<>();
        private final LinkedHashSet<String> classPackages = new LinkedHashSet<>();
        private String versionSource;

        private LibraryAccumulator(String groupId, String artifactId, String version) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.version = version;
        }

        private void add(NestedLibraryMetadata library) {
            if (versionSource == null && hasText(library.version())) {
                versionSource = library.pomPropertiesEntry() != null
                        ? LibraryVersionResolver.SOURCE_POM_PROPERTIES
                        : LibraryVersionResolver.SOURCE_NESTED_JAR;
            }
            jarEntries.add(library.jarEntry());
            classPackages.addAll(library.classPackages());
        }

        private void addPackageMatch(PackageLibraryMatch match) {
            classPackages.add(match.packageName());
        }

        private LibraryCatalogEntry toEntry(List<ArtifactVerificationResult> checks) {
            ArtifactPresence presence = combinePresence(checks);
            String detail = details(checks);
            if (checks.isEmpty()) {
                if (groupId == null || artifactId == null) {
                    detail = "Maven koordinatı çözülemedi";
                } else if (version == null || version.isBlank()) {
                    detail = "Paket eşleşti ancak Maven sürümü bulunamadı";
                } else {
                    detail = "Artifactory doğrulama sonucu yok";
                }
            }
            return new LibraryCatalogEntry(
                    groupId, artifactId, version,
                    List.copyOf(jarEntries), List.copyOf(classPackages), presence,
                    checks.stream().map(ArtifactVerificationResult::checkedUrl)
                            .filter(LibraryListMerger::hasText).distinct().sorted().toList(),
                    detail, versionSource);
        }

        private static ArtifactPresence combinePresence(List<ArtifactVerificationResult> checks) {
            if (checks.isEmpty()) {
                return ArtifactPresence.UNKNOWN;
            }
            // One confirmed copy proves the shared Maven artifact exists.
            if (checks.stream().anyMatch(check -> check.presence() == ArtifactPresence.FOUND)) {
                return ArtifactPresence.FOUND;
            }
            // Network or server errors must not be mislabeled as a missing artifact.
            if (checks.stream().anyMatch(check -> check.presence() == ArtifactPresence.UNKNOWN)) {
                return ArtifactPresence.UNKNOWN;
            }
            return ArtifactPresence.NOT_FOUND;
        }

        private static String details(List<ArtifactVerificationResult> checks) {
            return checks.stream()
                    .map(ArtifactVerificationResult::detail)
                    .filter(LibraryListMerger::hasText)
                    .distinct()
                    .sorted()
                    .reduce((first, next) -> first + "; " + next)
                    .orElse(null);
        }
    }
}
