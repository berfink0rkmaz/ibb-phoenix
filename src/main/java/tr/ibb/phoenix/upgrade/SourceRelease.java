package tr.ibb.phoenix.upgrade;

import java.util.Set;

/**
 * The Java release a project is written for, as read from its pom.xml.
 *
 * @param release the release (8, 11, 17, ...), or null when the pom does not say or it cannot be read
 * @param origin  where it was read, e.g. "pom.xml, maven.compiler.release"; null when not found
 * @param message why it was not found, shown to the user; null when it was found
 */
public record SourceRelease(Integer release, String origin, String message) {
    /** The releases the conversion works between. */
    public static final Set<Integer> SUPPORTED = Set.of(8, 11, 17, 21, 25);

    static SourceRelease found(int release, String origin) {
        return new SourceRelease(release, origin, null);
    }

    static SourceRelease notFound(String message) {
        return new SourceRelease(null, null, message);
    }

    /** False when nothing was found, or the release is not one of 8, 11, 17, 21, 25 (e.g. 1.6, 15). */
    public boolean supported() {
        return release != null && SUPPORTED.contains(release);
    }
}
