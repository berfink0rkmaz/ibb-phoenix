package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.NestedJarLibraryScanner;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Checks whether known dependency JARs exist in the configured Artifactory repository.
 */
@Component
public class MavenArtifactRepositoryVerifier {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final URI repositoryBaseUri;
    private final KnownLibraryCoordinateMapper coordinateMapper;
    private final NestedJarLibraryScanner libraryScanner;
    private final HttpClient httpClient;

    public MavenArtifactRepositoryVerifier(
            @Value("${phoenix.artifactory.base-url:http://sdlc2:8282/artifactory/repo}") URI repositoryBaseUri,
            KnownLibraryCoordinateMapper coordinateMapper,
            NestedJarLibraryScanner libraryScanner) {
        this.repositoryBaseUri = normalizeBaseUri(repositoryBaseUri);
        this.coordinateMapper = coordinateMapper;
        this.libraryScanner = libraryScanner;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** Scans a fat JAR and checks each dependency whose coordinates are known. */
    public List<ArtifactVerificationResult> verify(Path fatJarPath) throws IOException {
        List<ArtifactVerificationResult> results = new ArrayList<>();
        for (NestedLibraryMetadata library : libraryScanner.scan(fatJarPath)) {
            Optional<LibraryCoordinate> coordinate = resolveCoordinate(library);
            // Skip unverifiable entries when neither Maven metadata nor package mapping gives a coordinate.
            if (coordinate.isEmpty() || library.version() == null || library.version().isBlank()) {
                continue;
            }
            results.add(check(library, coordinate.get()));
        }
        return List.copyOf(results);
    }

    /** Checks one versioned JAR and keeps network errors distinct from a 404. */
    public ArtifactVerificationResult check(NestedLibraryMetadata library, LibraryCoordinate coordinate) {
        // HEAD confirms the JAR exists without downloading its contents.
        URI pomUri = artifactJarUri(coordinate, library.version());
        HttpRequest request = HttpRequest.newBuilder(pomUri)
                .timeout(REQUEST_TIMEOUT)
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            // Only 404 means absent; other HTTP failures may be temporary or permission-related.
            ArtifactPresence presence = response.statusCode() == 200
                    ? ArtifactPresence.FOUND
                    : response.statusCode() == 404
                    ? ArtifactPresence.NOT_FOUND
                    : ArtifactPresence.UNKNOWN;
            String detail = presence == ArtifactPresence.UNKNOWN
                    ? "Artifactory HTTP status " + response.statusCode() : null;
            return new ArtifactVerificationResult(library, coordinate, presence, pomUri.toString(), detail);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new ArtifactVerificationResult(
                    library, coordinate, ArtifactPresence.UNKNOWN, pomUri.toString(), "Request interrupted");
        } catch (IOException exception) {
            return new ArtifactVerificationResult(
                    library, coordinate, ArtifactPresence.UNKNOWN, pomUri.toString(), exception.getMessage());
        }
    }

    private Optional<LibraryCoordinate> resolveCoordinate(NestedLibraryMetadata library) {
        if (library.groupId() != null && !library.groupId().isBlank()
                && library.artifactId() != null && !library.artifactId().isBlank()) {
            return Optional.of(new LibraryCoordinate(library.groupId(), library.artifactId()));
        }
        List<LibraryCoordinate> mappedCoordinates = library.classPackages().stream()
                .map(coordinateMapper::findByPackageName)
                .flatMap(Optional::stream)
                .distinct()
                .toList();
        Optional<LibraryCoordinate> exactArtifactMatch = mappedCoordinates.stream()
                .filter(candidate -> candidate.artifactId().equals(library.artifactId()))
                .findFirst();
        if (exactArtifactMatch.isPresent()) {
            return exactArtifactMatch;
        }
        if (library.artifactId() == null || library.artifactId().isBlank()) {
            return mappedCoordinates.stream().findFirst();
        }
        return Optional.empty();
    }

    private URI artifactJarUri(LibraryCoordinate coordinate, String version) {
        String groupPath = coordinate.groupId().replace('.', '/');
        String artifactId = coordinate.artifactId();
        String relativePath = groupPath + "/" + artifactId + "/" + version + "/"
                + artifactId + "-" + version + ".jar";
        return URI.create(repositoryBaseUri.toString() + relativePath);
    }

    private static URI normalizeBaseUri(URI uri) {
        String value = uri.toString();
        return URI.create(value.endsWith("/") ? value : value + "/");
    }
}
