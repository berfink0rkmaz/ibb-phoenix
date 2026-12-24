package tr.ibb.phoenix.web;

import java.nio.file.Path;
import java.util.Optional;

/** Resolves a file inside a job's project folder and refuses any path that would leave it. */
public final class ProjectFiles {
    private ProjectFiles() {
    }

    /**
     * Returns {@code root/relativePath} only when the normalized result is still inside
     * {@code root}, so "../" or an absolute path can never reach other files on the server.
     */
    public static Optional<Path> resolveInside(Path root, String relativePath) {
        if (root == null || relativePath == null || relativePath.isBlank()) {
            return Optional.empty();
        }
        Path projectRoot = root.toAbsolutePath().normalize();
        Path resolved;
        try {
            resolved = projectRoot.resolve(relativePath).normalize();
        } catch (java.nio.file.InvalidPathException invalid) {
            return Optional.empty();
        }
        return resolved.startsWith(projectRoot) && !resolved.equals(projectRoot)
                ? Optional.of(resolved) : Optional.empty();
    }
}
