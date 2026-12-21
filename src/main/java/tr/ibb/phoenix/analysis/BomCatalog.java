package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Downloads BOM poms (bills of materials) from the configured repository and lists the
 * dependency versions they manage. A BOM is the version list a library family publishes, for
 * example {@code spring-boot-dependencies-2.7.18.pom}: it names the exact versions of the
 * libraries tested together with that release.
 */
@Component
public class BomCatalog {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    /** Limit for parent and import chains; real BOMs need two or three levels. */
    private static final int MAX_DEPTH = 6;

    private final URI repositoryBaseUri;
    private final PomDownloader downloader;

    /**
     * One pom to read.
     *
     * @param withParents also take the managed versions its parent poms define
     * @param mustManage  when set, the pom is used only if it lists exactly this library and
     *                    version. This confirms a BOM chosen from a library's version (spring-core
     *                    5.3.31 → spring-framework-bom 5.3.31) instead of assuming the two match.
     */
    public record Anchor(VersionedCoordinate coordinate, boolean withParents, String label,
            VersionedCoordinate mustManage) {
        public Anchor(VersionedCoordinate coordinate, boolean withParents, String label) {
            this(coordinate, withParents, label, null);
        }
    }

    /**
     * @param versions g:a → (version → label of the BOM that gave it). Several versions for one
     *                 coordinate mean the BOMs disagree.
     * @param failures poms that could not be downloaded or read
     */
    public record ManagedVersions(Map<String, Map<String, String>> versions, List<String> failures) {
        public ManagedVersions {
            versions = Map.copyOf(versions);
            failures = List.copyOf(failures);
        }
    }

    /** Fetches a pom; an empty result means the repository answered 404. */
    @FunctionalInterface
    interface PomDownloader {
        Optional<byte[]> download(URI uri) throws IOException, InterruptedException;
    }

    @Autowired
    public BomCatalog(@Value("${phoenix.artifactory.base-url:http://sdlc2:8282/artifactory/repo}") URI repositoryBaseUri) {
        this(repositoryBaseUri, defaultDownloader(repositoryBaseUri));
    }

    BomCatalog(URI repositoryBaseUri, PomDownloader downloader) {
        String base = repositoryBaseUri.toString();
        this.repositoryBaseUri = URI.create(base.endsWith("/") ? base : base + "/");
        this.downloader = downloader;
    }

    private static PomDownloader defaultDownloader(URI repositoryBaseUri) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .proxy(MavenArtifactRepositoryVerifier.noProxySelector(repositoryBaseUri,
                        System.getenv().getOrDefault("NO_PROXY", System.getenv().get("no_proxy")),
                        ProxySelector.getDefault()))
                .build();
        return uri -> {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT).GET().build();
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 404) {
                return Optional.empty();
            }
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode());
            }
            return Optional.of(response.body());
        };
    }

    /** Reads every anchor; poms that cannot be downloaded are skipped and listed as failures. */
    public ManagedVersions load(Collection<Anchor> anchors) {
        Loader loader = new Loader();
        Map<String, Map<String, String>> versions = new TreeMap<>();
        for (Anchor anchor : anchors) {
            Map<String, String> managed = loader.managed(anchor.coordinate(), anchor.withParents(), 0, new HashSet<>());
            VersionedCoordinate required = anchor.mustManage();
            if (required != null && !managed.isEmpty()
                    && !required.version().equals(managed.get(required.groupId() + ":" + required.artifactId()))) {
                loader.failures.add(anchor.coordinate().gav() + ": " + required.gav() + " sürümünü listelemiyor");
                continue;
            }
            managed.forEach((coordinate, version) ->
                    versions.computeIfAbsent(coordinate, ignored -> new TreeMap<>())
                            .putIfAbsent(version, anchor.label()));
        }
        return new ManagedVersions(versions, loader.failures);
    }

    URI pomUri(VersionedCoordinate coordinate) {
        return URI.create(repositoryBaseUri + coordinate.groupId().replace('.', '/') + "/"
                + coordinate.artifactId() + "/" + coordinate.version() + "/"
                + coordinate.artifactId() + "-" + coordinate.version() + ".pom");
    }

    /** Holds the poms of one load() call, so each is downloaded only once. */
    private final class Loader {
        private final Map<String, Optional<PomFile>> poms = new HashMap<>();
        private final List<String> failures = new ArrayList<>();

        private Optional<PomFile> pom(VersionedCoordinate coordinate) {
            return poms.computeIfAbsent(coordinate.gav(), ignored -> {
                try {
                    Optional<byte[]> bytes = downloader.download(pomUri(coordinate));
                    if (bytes.isEmpty()) {
                        failures.add(coordinate.gav() + ": depoda yok (404)");
                        return Optional.empty();
                    }
                    return Optional.of(PomFile.parse(bytes.get()));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    failures.add(coordinate.gav() + ": istek kesildi");
                    return Optional.empty();
                } catch (IOException exception) {
                    failures.add(coordinate.gav() + ": " + exception.getMessage());
                    return Optional.empty();
                }
            });
        }

        /** Properties visible in this pom: inherited from its parents, then its own. */
        private Map<String, String> properties(VersionedCoordinate coordinate, int depth) {
            Optional<PomFile> pom = pom(coordinate);
            if (pom.isEmpty()) {
                return Map.of();
            }
            VersionedCoordinate parent = pom.get().parent();
            Map<String, String> inherited = parent != null && parent.complete() && depth < MAX_DEPTH
                    ? properties(parent, depth + 1) : Map.of();
            return pom.get().effectiveProperties(inherited);
        }

        /**
         * Managed versions in Maven's order of precedence: this pom's own entries, then those
         * inherited from its parents (when asked for), then imported BOMs. The first one wins.
         */
        private Map<String, String> managed(
                VersionedCoordinate coordinate, boolean withParents, int depth, Set<String> visiting) {
            Map<String, String> result = new LinkedHashMap<>();
            if (depth > MAX_DEPTH || !visiting.add(coordinate.gav())) {
                return result;
            }
            Optional<PomFile> pom = pom(coordinate);
            if (pom.isEmpty()) {
                visiting.remove(coordinate.gav());
                return result;
            }
            Map<String, String> properties = properties(coordinate, 0);
            List<VersionedCoordinate> imports = new ArrayList<>();
            for (PomFile.Dependency dependency : pom.get().managedDependencies()) {
                VersionedCoordinate resolved = new VersionedCoordinate(
                        PomFile.resolve(dependency.groupId(), properties),
                        PomFile.resolve(dependency.artifactId(), properties),
                        PomFile.resolve(dependency.version(), properties));
                if (!resolved.complete()) {
                    continue;
                }
                if (dependency.isBomImport()) {
                    imports.add(resolved);
                } else {
                    result.putIfAbsent(resolved.groupId() + ":" + resolved.artifactId(), resolved.version());
                }
            }
            VersionedCoordinate parent = pom.get().parent();
            if (withParents && parent != null && parent.complete()) {
                managed(parent, true, depth + 1, visiting).forEach(result::putIfAbsent);
            }
            for (VersionedCoordinate imported : imports) {
                managed(imported, false, depth + 1, visiting).forEach(result::putIfAbsent);
            }
            visiting.remove(coordinate.gav());
            return result;
        }
    }
}
