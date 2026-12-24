package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.URI;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArtifactoryStatusServiceTest {
    private static final URI BASE_URI = URI.create("http://sdlc2:8282/artifactory/repo");

    @Test
    void reportsReachableServerWithLatency() {
        AtomicLong nanos = new AtomicLong();
        ArtifactoryStatusService service = new ArtifactoryStatusService(BASE_URI, request -> {
            nanos.addAndGet(12_000_000L);
            return 200;
        }, nanos::get);

        ArtifactoryStatus status = service.check();

        assertTrue(status.reachable());
        assertEquals("sdlc2:8282", status.host());
        assertEquals(12, status.latencyMs());
        assertEquals(200, status.statusCode());
    }

    @Test
    void anyHttpAnswerCountsAsReachable() {
        ArtifactoryStatusService service = new ArtifactoryStatusService(BASE_URI, request -> 401, System::nanoTime);

        assertTrue(service.check().reachable());
    }

    @Test
    void reportsUnreachableServerWithoutThrowing() {
        ArtifactoryStatusService service = new ArtifactoryStatusService(BASE_URI, request -> {
            throw new ConnectException("Connection refused");
        }, System::nanoTime);

        ArtifactoryStatus status = service.check();

        assertFalse(status.reachable());
        assertEquals(-1, status.latencyMs());
        assertEquals(-1, status.statusCode());
    }

    @Test
    void showsHostWithoutPortWhenUriHasNone() {
        ArtifactoryStatusService service = new ArtifactoryStatusService(
                URI.create("http://artifactory.local/repo"), request -> 200, System::nanoTime);

        assertEquals("artifactory.local", service.displayHost());
    }
}
