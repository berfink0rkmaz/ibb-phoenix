package tr.ibb.phoenix.web;

/**
 * Result of one Artifactory reachability check, shown as the live badge in the top bar.
 *
 * @param host       host and port shown to the user, for example {@code sdlc2:8282}
 * @param reachable  true when the server answered with any HTTP status
 * @param latencyMs  round trip time in milliseconds, or -1 when the server could not be reached
 * @param statusCode HTTP status the server answered with, or -1 when there was no answer
 */
public record ArtifactoryStatus(String host, boolean reachable, long latencyMs, int statusCode) {
}
