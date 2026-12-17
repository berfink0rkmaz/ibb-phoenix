package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.NestedJarLibraryScanner;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URI;
import java.net.SocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks whether known dependency JARs exist in the configured Artifactory repository.
 */
@Component
public class MavenArtifactRepositoryVerifier {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private final URI repositoryBaseUri;
    private final KnownLibraryCoordinateMapper coordinateMapper;
    private final NestedJarLibraryScanner libraryScanner;
    private final HttpStatusChecker httpStatusChecker;

    @Autowired
    public MavenArtifactRepositoryVerifier(
            @Value("${phoenix.artifactory.base-url:http://sdlc2:8282/artifactory/repo}") URI repositoryBaseUri,
            KnownLibraryCoordinateMapper coordinateMapper,
            NestedJarLibraryScanner libraryScanner) {
        this(repositoryBaseUri, coordinateMapper, libraryScanner,
                defaultHttpStatusChecker(repositoryBaseUri));
    }

    MavenArtifactRepositoryVerifier(
            URI repositoryBaseUri,
            KnownLibraryCoordinateMapper coordinateMapper,
            NestedJarLibraryScanner libraryScanner,
            HttpStatusChecker httpStatusChecker) {
        this.repositoryBaseUri = normalizeBaseUri(repositoryBaseUri);
        this.coordinateMapper = coordinateMapper;
        this.libraryScanner = libraryScanner;
        this.httpStatusChecker = httpStatusChecker;
    }

    private static HttpStatusChecker defaultHttpStatusChecker(URI repositoryBaseUri) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .proxy(noProxySelector(repositoryBaseUri,
                        System.getenv().getOrDefault("NO_PROXY", System.getenv().get("no_proxy")),
                        ProxySelector.getDefault()))
                .build();
        return request -> httpClient.send(
                request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @FunctionalInterface
    interface HttpStatusChecker {
        int send(HttpRequest request) throws IOException, InterruptedException;
    }

    static ProxySelector noProxySelector(URI repositoryUri, String noProxy, ProxySelector fallback) {
        String repositoryHost = repositoryUri.getHost();
        List<String> bypassRules = noProxy == null ? List.of() : List.of(noProxy.split(","));
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                String host = uri.getHost();
                if (host != null && (host.equalsIgnoreCase(repositoryHost)
                        || matchesNoProxy(host, uri.getPort(), bypassRules))) {
                    return List.of(Proxy.NO_PROXY);
                }
                return fallback == null ? List.of(Proxy.NO_PROXY) : fallback.select(uri);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException exception) {
                if (fallback != null) {
                    fallback.connectFailed(uri, address, exception);
                }
            }
        };
    }

    private static boolean matchesNoProxy(String host, int port, List<String> rules) {
        String normalizedHost = host.toLowerCase();
        for (String rawRule : rules) {
            String rule = rawRule.trim().toLowerCase();
            if (rule.isEmpty()) {
                continue;
            }
            if ("*".equals(rule)) {
                return true;
            }
            String[] pieces = rule.split(":", 2);
            if (pieces.length == 2 && port >= 0 && !pieces[1].equals(Integer.toString(port))) {
                continue;
            }
            String domain = pieces[0].startsWith(".") ? pieces[0].substring(1) : pieces[0];
            if (normalizedHost.equals(domain) || normalizedHost.endsWith("." + domain)) {
                return true;
            }
        }
        return false;
    }

    /** Scans a fat JAR and checks each dependency whose coordinates are known. */
    public List<ArtifactVerificationResult> verify(Path fatJarPath) throws IOException {
        return verify(libraryScanner.scan(fatJarPath));
    }

    /** Checks a previously scanned list so callers can reuse the same archive scan. */
    public List<ArtifactVerificationResult> verify(List<NestedLibraryMetadata> libraries) {
        List<ArtifactVerificationResult> results = new ArrayList<>();
        for (NestedLibraryMetadata library : libraries) {
            var coordinate = coordinateMapper.findForLibrary(library);
            // Entries without a coordinate or version cannot be queried in Maven layout.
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
        URI artifactUri = artifactJarUri(coordinate, library.version());
        HttpRequest request = HttpRequest.newBuilder(artifactUri)
                .timeout(REQUEST_TIMEOUT)
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .build();
        try {
            int statusCode = httpStatusChecker.send(request);
            // Only 404 means absent; other HTTP failures may be temporary or permission-related.
            ArtifactPresence presence = statusCode == 200
                    ? ArtifactPresence.FOUND
                    : statusCode == 404
                    ? ArtifactPresence.NOT_FOUND
                    : ArtifactPresence.UNKNOWN;
            String detail = presence == ArtifactPresence.UNKNOWN
                    ? "Artifactory HTTP status " + statusCode : null;
            return new ArtifactVerificationResult(library, coordinate, presence, artifactUri.toString(), detail);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new ArtifactVerificationResult(
                    library, coordinate, ArtifactPresence.UNKNOWN, artifactUri.toString(), "Request interrupted");
        } catch (IOException exception) {
            return new ArtifactVerificationResult(
                    library, coordinate, ArtifactPresence.UNKNOWN, artifactUri.toString(), exception.getMessage());
        }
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
