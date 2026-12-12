package tr.ibb.phoenix.archive;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Copies application resources from a JAR into a generated Maven project.
 */
@Component
public class JarResourceExtractor {
    /** Copies non-class application resources and returns their project-relative paths. */
    public List<String> copyResources(Path inputJar, Path outputProjectDirectory)
            throws IOException {
        if (inputJar == null || !Files.isRegularFile(inputJar)) {
            throw new IOException("JAR file does not exist: " + inputJar);
        }
        if (outputProjectDirectory == null) {
            throw new IllegalArgumentException("Output project directory must not be null");
        }

        Path resourceRoot = outputProjectDirectory.toAbsolutePath()
                .normalize()
                .resolve("src/main/resources");
        Files.createDirectories(resourceRoot);

        List<String> copiedFiles = new ArrayList<>();
        try (JarFile jarFile = new JarFile(inputJar.toFile())) {
            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }

                String resourceName = resourceName(entry.getName());
                if (resourceName == null || resourceName.isBlank()) {
                    continue;
                }

                Path target = resourceRoot.resolve(resourceName).normalize();
                // Reject archive paths that would escape src/main/resources.
                if (!target.startsWith(resourceRoot)) {
                    throw new IOException(
                            "JAR contains an unsafe resource path: " + entry.getName());
                }
                Files.createDirectories(target.getParent());
                try (InputStream input = jarFile.getInputStream(entry)) {
                    Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                }
                copiedFiles.add(outputProjectDirectory.toAbsolutePath()
                        .normalize()
                        .relativize(target)
                        .toString()
                        .replace(target.getFileSystem().getSeparator(), "/"));
            }
        }

        Collections.sort(copiedFiles);
        return List.copyOf(copiedFiles);
    }

    private static String resourceName(String entryName) {
        if (entryName.endsWith(".class")) {
            return null;
        }
        if (entryName.startsWith("BOOT-INF/classes/")) {
            return entryName.substring("BOOT-INF/classes/".length());
        }
        if (entryName.startsWith("WEB-INF/classes/")) {
            return entryName.substring("WEB-INF/classes/".length());
        }
        if (entryName.startsWith("BOOT-INF/")
                || entryName.startsWith("WEB-INF/")
                || entryName.startsWith("META-INF/")) {
            return null;
        }
        return entryName;
    }
}
