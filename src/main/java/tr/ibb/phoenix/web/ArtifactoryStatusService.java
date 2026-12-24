package tr.ibb.phoenix.web;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Checks with a short timeout whether the company Artifactory answers, so the top bar
 * can show a green or red badge. A slow or missing server never blocks the page:
 * the browser asks for this status separately after the page has loaded.
 */
@Service
@ConditionalOnWebApplication
public class ArtifactoryStatusService {
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(3);

    private final URI repositoryBaseUri;
    private final StatusProbe probe;
    private final LongSupplier clock;

    @Autowired
    public ArtifactoryStatusService(
            @Value("${phoenix.artifactory.base-url:http://sdlc2:8282/artifactory/repo}") URI repositoryBaseUri) {
        this(repositoryBaseUri, defaultProbe(), System::nanoTime);
    }

    ArtifactoryStatusService(URI repositoryBaseUri, StatusProbe probe, LongSupplier clock) {
        this.repositoryBaseUri = repositoryBaseUri;
        this.probe = probe;
        this.clock = clock;
    }

    /** Host and port as shown in the badge, for example {@code sdlc2:8282}. */
    public String displayHost() {
        String host = repositoryBaseUri.getHost() == null ? repositoryBaseUri.toString() : repositoryBaseUri.getHost();
        return repositoryBaseUri.getPort() < 0 ? host : host + ":" + repositoryBaseUri.getPort();
    }

    public ArtifactoryStatus check() {
        HttpRequest request = HttpRequest.newBuilder(repositoryBaseUri)
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
                .timeout(REQUEST_TIMEOUT)
                .build();
        long start = clock.getAsLong();
        try {
            int statusCode = probe.send(request);
            long latencyMs = Duration.ofNanos(clock.getAsLong() - start).toMillis();
            return new ArtifactoryStatus(displayHost(), true, latencyMs, statusCode);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return unreachable();
        } catch (IOException | RuntimeException exception) {
            return unreachable();
        }
    }

    private ArtifactoryStatus unreachable() {
        return new ArtifactoryStatus(displayHost(), false, -1, -1);
    }

    private static StatusProbe defaultProbe() {
        // Artifactory is inside the company network, so the request never goes through a proxy.
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .proxy(HttpClient.Builder.NO_PROXY)
                .build();
        return request -> httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @FunctionalInterface
    interface StatusProbe {
        int send(HttpRequest request) throws IOException, InterruptedException;
    }
}
