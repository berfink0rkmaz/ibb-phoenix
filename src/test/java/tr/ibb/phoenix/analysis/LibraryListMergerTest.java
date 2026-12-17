package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LibraryListMergerTest {
    private final LibraryListMerger merger =
            new LibraryListMerger(new KnownLibraryCoordinateMapper());

    @Test
    void mergesDuplicateCoordinatesAndKeepsRepositoryStatus() {
        NestedLibraryMetadata withMetadata = library(
                "BOOT-INF/lib/spring-context-5.3.31.jar",
                "org.springframework", "spring-context", "5.3.31",
                List.of("org.springframework.context"));
        NestedLibraryMetadata withPackageMatch = library(
                "WEB-INF/lib/spring-context-5.3.31.jar",
                null, "spring-context", "5.3.31",
                List.of("org.springframework.context.annotation"));
        NestedLibraryMetadata missing = library(
                "BOOT-INF/lib/snakeyaml-1.30.jar",
                "org.yaml", "snakeyaml", "1.30", List.of("org.yaml.snakeyaml"));

        List<ArtifactVerificationResult> checks = List.of(
                check(withMetadata, new LibraryCoordinate("org.springframework", "spring-context"),
                        ArtifactPresence.FOUND),
                check(missing, new LibraryCoordinate("org.yaml", "snakeyaml"),
                        ArtifactPresence.NOT_FOUND));

        List<LibraryCatalogEntry> result = merger.merge(
                List.of(withMetadata, withPackageMatch, missing), checks);

        assertEquals(2, result.size());
        LibraryCatalogEntry spring = result.stream()
                .filter(entry -> "spring-context".equals(entry.artifactId()))
                .findFirst().orElseThrow();
        assertEquals("org.springframework:spring-context:5.3.31", spring.gav());
        assertEquals(2, spring.jarEntries().size());
        assertEquals(2, spring.classPackages().size());
        assertEquals(ArtifactPresence.FOUND, spring.artifactPresence());
        assertEquals("bulundu", spring.statusLabel());

        LibraryCatalogEntry snakeYaml = result.stream()
                .filter(entry -> "snakeyaml".equals(entry.artifactId()))
                .findFirst().orElseThrow();
        assertEquals(ArtifactPresence.NOT_FOUND, snakeYaml.artifactPresence());
        assertEquals("bulunamadı", snakeYaml.statusLabel());
    }

    @Test
    void keepsUnknownCoordinatesSeparateAndDoesNotCallThemMissing() {
        NestedLibraryMetadata unknown = library(
                "BOOT-INF/lib/custom-1.0.jar", null, "custom", "1.0",
                List.of("com.example.custom"));

        LibraryCatalogEntry entry = merger.merge(List.of(unknown), List.of()).getFirst();

        assertEquals(ArtifactPresence.UNKNOWN, entry.artifactPresence());
        assertEquals("belirsiz", entry.statusLabel());
        assertEquals("Maven koordinatı çözülemedi", entry.detail());
        assertNull(entry.gav());
    }

    @Test
    void mergesIndependentPackageMatchesWithMetadataAndKeepsVersionlessCandidates() {
        NestedLibraryMetadata spring = library(
                "BOOT-INF/lib/spring-context-5.3.31.jar",
                "org.springframework", "spring-context", "5.3.31", List.of());
        PackageLibraryMatch springMatch = new PackageLibraryMatch(
                "org.springframework.context", "org.springframework", "spring-context");
        PackageLibraryMatch slf4jMatch = new PackageLibraryMatch(
                "org.slf4j.helpers", "org.slf4j", "slf4j-api");
        List<ArtifactVerificationResult> checks = List.of(
                check(spring, springMatch.coordinate(), ArtifactPresence.FOUND));

        List<LibraryCatalogEntry> result = merger.merge(
                List.of(spring), List.of(springMatch, slf4jMatch), checks);

        assertEquals(2, result.size());
        LibraryCatalogEntry mergedSpring = result.stream()
                .filter(entry -> "spring-context".equals(entry.artifactId()))
                .findFirst().orElseThrow();
        assertEquals("org.springframework:spring-context:5.3.31", mergedSpring.gav());
        assertEquals(List.of("org.springframework.context"), mergedSpring.classPackages());
        assertEquals(ArtifactPresence.FOUND, mergedSpring.artifactPresence());

        LibraryCatalogEntry packageOnly = result.stream()
                .filter(entry -> "slf4j-api".equals(entry.artifactId()))
                .findFirst().orElseThrow();
        assertEquals("org.slf4j:slf4j-api", packageOnly.gav());
        assertNull(packageOnly.version());
        assertEquals(ArtifactPresence.UNKNOWN, packageOnly.artifactPresence());
        assertEquals("Paket eşleşti ancak Maven sürümü bulunamadı", packageOnly.detail());
    }

    private static ArtifactVerificationResult check(
            NestedLibraryMetadata library,
            LibraryCoordinate coordinate,
            ArtifactPresence presence) {
        return new ArtifactVerificationResult(
                library, coordinate, presence,
                "http://artifactory.test/" + coordinate.gav(), null);
    }

    private static NestedLibraryMetadata library(
            String entry, String groupId, String artifactId, String version, List<String> packages) {
        return new NestedLibraryMetadata(entry, groupId, artifactId, version, null, packages);
    }
}
