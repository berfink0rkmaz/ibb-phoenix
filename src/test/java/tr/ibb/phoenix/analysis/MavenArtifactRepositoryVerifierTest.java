package tr.ibb.phoenix.analysis;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.archive.NestedJarLibraryScanner;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenArtifactRepositoryVerifierTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void checksMavenPomAndDistinguishesFoundFromMissing() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/repo/", exchange -> {
            int status = exchange.getRequestURI().getPath().contains("present-lib") ? 200 : 404;
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();

        URI repo = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/repo/");
        MavenArtifactRepositoryVerifier verifier = new MavenArtifactRepositoryVerifier(
                repo, new KnownLibraryCoordinateMapper(), new NestedJarLibraryScanner());
        NestedLibraryMetadata present = library("present-lib", "1.2.3");
        NestedLibraryMetadata missing = library("missing-lib", "4.5.6");

        ArtifactVerificationResult found = verifier.check(
                present, new LibraryCoordinate("com.example", "present-lib"));
        ArtifactVerificationResult notFound = verifier.check(
                missing, new LibraryCoordinate("com.example", "missing-lib"));

        assertEquals(ArtifactPresence.FOUND, found.presence());
        assertTrue(found.checkedUrl().endsWith(
                "/com/example/present-lib/1.2.3/present-lib-1.2.3.jar"));
        assertEquals(ArtifactPresence.NOT_FOUND, notFound.presence());
    }

    private static NestedLibraryMetadata library(String artifactId, String version) {
        return new NestedLibraryMetadata(
                "BOOT-INF/lib/" + artifactId + "-" + version + ".jar",
                null, artifactId, version, null, List.of());
    }
}
