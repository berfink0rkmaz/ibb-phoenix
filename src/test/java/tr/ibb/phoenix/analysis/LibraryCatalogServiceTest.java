package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.archive.NestedJarLibraryScanner;

import java.net.URI;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibraryCatalogServiceTest {
    @Test
    void mapsOuterJarPackagesSeparatelyThenMergesThemWithVerifiedNestedLibraries() throws Exception {
        NestedJarLibraryScanner scanner = new NestedJarLibraryScanner();
        KnownLibraryCoordinateMapper mapper = new KnownLibraryCoordinateMapper();
        MavenArtifactRepositoryVerifier verifier = new MavenArtifactRepositoryVerifier(
                URI.create("http://artifactory.test/repo/"), mapper, scanner,
                request -> 200);
        LibraryCatalogService service = new LibraryCatalogService(
                scanner, verifier, new LibraryListMerger(mapper), mapper);

        LibraryCatalogResult result = service.listLibraries(
                Path.of("fixtures/boot/fixture-boot.jar"),
                List.of("org.springframework.context.annotation", "org.slf4j.helpers"));

        assertEquals(2, result.packageMatches().size());
        assertTrue(result.packageMatches().stream()
                .anyMatch(match -> match.gav().equals("org.springframework:spring-context")));
        assertTrue(result.packageMatches().stream()
                .anyMatch(match -> match.gav().equals("org.slf4j:slf4j-api")));

        LibraryCatalogEntry spring = result.mergedLibraries().stream()
                .filter(entry -> "spring-context".equals(entry.artifactId()))
                .findFirst().orElseThrow();
        assertTrue(spring.version() != null && !spring.version().isBlank());
        assertEquals(ArtifactPresence.FOUND, spring.artifactPresence());
        assertTrue(spring.classPackages().contains("org.springframework.context.annotation"));
    }
}
