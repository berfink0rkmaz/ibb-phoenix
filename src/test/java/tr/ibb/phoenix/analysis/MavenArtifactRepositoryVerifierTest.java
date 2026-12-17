package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.archive.NestedJarLibraryScanner;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.net.URI;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenArtifactRepositoryVerifierTest {
    @Test
    void checksArtifactJarAndDistinguishesFoundFromMissing() throws Exception {
        List<HttpRequest> requests = new ArrayList<>();
        MavenArtifactRepositoryVerifier.HttpStatusChecker statusChecker = request -> {
            requests.add(request);
            return request.uri().getPath().contains("present-lib") ? 200 : 404;
        };
        MavenArtifactRepositoryVerifier verifier = new MavenArtifactRepositoryVerifier(
                URI.create("http://artifactory.test/repo/"),
                new KnownLibraryCoordinateMapper(),
                new NestedJarLibraryScanner(),
                statusChecker);
        NestedLibraryMetadata present = library("present-lib", "1.2.3");
        NestedLibraryMetadata missing = library("missing-lib", "4.5.6");

        ArtifactVerificationResult found = verifier.check(
                present, new LibraryCoordinate("com.example", "present-lib"));
        ArtifactVerificationResult notFound = verifier.check(
                missing, new LibraryCoordinate("com.example", "missing-lib"));

        assertEquals(ArtifactPresence.FOUND, found.presence());
        assertTrue(found.checkedUrl().endsWith(
                "/com/example/present-lib/1.2.3/present-lib-1.2.3.jar"));
        assertEquals("HEAD", requests.getFirst().method());
        assertEquals(ArtifactPresence.NOT_FOUND, notFound.presence());
        assertEquals(2, requests.size());
    }

    @Test
    void treatsUnauthorizedArtifactAsUnverified() {
        MavenArtifactRepositoryVerifier verifier = new MavenArtifactRepositoryVerifier(
                URI.create("http://artifactory.test/repo/"),
                new KnownLibraryCoordinateMapper(),
                new NestedJarLibraryScanner(),
                request -> 401);

        ArtifactVerificationResult result = verifier.check(
                library("private-lib", "1.0.0"),
                new LibraryCoordinate("com.example", "private-lib"));

        assertEquals(ArtifactPresence.UNKNOWN, result.presence());
        assertTrue(result.detail().contains("401"));
    }

    @Test
    void bypassesTheConfiguredProxyForNoProxyAndRepositoryHosts() {
        ProxySelector fallback = ProxySelector.of(new InetSocketAddress("proxy.test", 8080));
        ProxySelector selector = MavenArtifactRepositoryVerifier.noProxySelector(
                URI.create("http://sdlc2:8282/artifactory/repo/"),
                "localhost,.internal.test",
                fallback);

        assertEquals(Proxy.NO_PROXY, selector.select(URI.create("http://sdlc2:8282/artifact.jar")).getFirst());
        assertEquals(Proxy.NO_PROXY, selector.select(URI.create("http://host.internal.test/file")).getFirst());
        assertEquals(Proxy.Type.HTTP,
                selector.select(URI.create("https://public.example/file")).getFirst().type());
    }

    private static NestedLibraryMetadata library(String artifactId, String version) {
        return new NestedLibraryMetadata(
                "BOOT-INF/lib/" + artifactId + "-" + version + ".jar",
                null, artifactId, version, null, List.of());
    }
}
