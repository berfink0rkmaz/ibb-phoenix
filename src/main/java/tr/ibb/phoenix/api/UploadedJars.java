package tr.ibb.phoenix.api;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Locale;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/** Shared upload handling for the REST endpoints: save, validate and clean up uploaded JARs. */
final class UploadedJars {
    static final String DEFAULT_FILE_NAME = "upload.jar";

    private UploadedJars() {
    }

    /** Writes the upload into {@code directory} under a safe name and checks that it is a JAR. */
    static Path save(MultipartFile file, Path directory) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new InvalidUploadException("Uploaded file is empty");
        }
        Files.createDirectories(directory);
        Path jar = directory.resolve(safeFileName(file.getOriginalFilename()));
        try (InputStream input = file.getInputStream()) {
            Files.copy(input, jar);
        }
        requireReadableJar(jar);
        return jar;
    }

    /** Keeps only the file name so reports show it, and blocks path tricks such as "../x.jar". */
    static String safeFileName(String originalFileName) {
        if (originalFileName == null || originalFileName.isBlank()) {
            return DEFAULT_FILE_NAME;
        }
        String name = originalFileName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.startsWith(".") || !name.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return DEFAULT_FILE_NAME;
        }
        return name;
    }

    /** Returns the file name without its ".jar" extension. */
    static String baseName(Path jar) {
        String name = jar.getFileName().toString();
        return name.toLowerCase(Locale.ROOT).endsWith(".jar") ? name.substring(0, name.length() - 4) : name;
    }

    /** Best-effort removal of a temporary folder; a leftover file must not fail the request. */
    static void deleteRecursively(Path directory) {
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Ignored on purpose, see method comment.
                }
            });
        } catch (IOException ignored) {
            // Ignored on purpose, see method comment.
        }
    }

    private static void requireReadableJar(Path jar) {
        try (JarFile ignored = new JarFile(jar.toFile())) {
            // Opening the archive is enough to reject files that are not ZIP/JAR archives.
        } catch (IOException exception) {
            throw new InvalidUploadException("Uploaded file is not a valid JAR");
        }
    }
}
