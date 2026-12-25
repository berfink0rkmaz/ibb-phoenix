package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Copies every nested library that was not confirmed in Artifactory into the output lib folder:
 * libraries the repository reported as missing (404) and libraries whose status is unknown
 * (no Maven coordinate, 401, network error). Only FOUND libraries come from the repository.
 */
@Component
public class MissingLibraryExtractor {
    /** Extracts every nested JAR that is not FOUND and returns their project-relative paths. */
    public List<String> copyToLib(
            Path sourceJar, Path projectDirectory, Collection<LibraryCatalogEntry> catalog) throws IOException {
        return copyToLib(sourceJar, projectDirectory, catalog, entry -> true);
    }

    /**
     * Same as {@link #copyToLib(Path, Path, Collection)}, but copies only the nested JARs that
     * {@code wanted} accepts, e.g. the ones the JAR's original pom does not bring in.
     */
    public List<String> copyToLib(Path sourceJar, Path projectDirectory, Collection<LibraryCatalogEntry> catalog,
            java.util.function.Predicate<String> wanted) throws IOException {
        if (sourceJar == null || !Files.isRegularFile(sourceJar)) {
            throw new IOException("JAR file does not exist: " + sourceJar);
        }
        if (projectDirectory == null || catalog == null) {
            throw new IllegalArgumentException("Project directory and library catalog are required");
        }

        Path projectRoot = projectDirectory.toAbsolutePath().normalize();
        Path libDirectory = projectRoot.resolve("lib");
        Files.createDirectories(libDirectory);
        List<String> copiedFiles = new ArrayList<>();
        Set<String> copiedEntries = new HashSet<>();
        Set<String> usedNames = new HashSet<>();

        try (JarFile jarFile = new JarFile(sourceJar.toFile())) {
            for (LibraryCatalogEntry library : catalog) {
                if (library.artifactPresence() == ArtifactPresence.FOUND) {
                    continue;
                }
                for (String entryName : library.jarEntries()) {
                    if (!wanted.test(entryName) || !copiedEntries.add(entryName)) {
                        continue;
                    }
                    if (!(entryName.startsWith("BOOT-INF/lib/") || entryName.startsWith("WEB-INF/lib/"))
                            || !entryName.endsWith(".jar")) {
                        throw new IOException("Unexpected nested library path: " + entryName);
                    }
                    JarEntry entry = jarFile.getJarEntry(entryName);
                    if (entry == null || entry.isDirectory()) {
                        throw new IOException("Nested library was not found in source JAR: " + entryName);
                    }
                    String fileName = uniqueFileName(entryName, usedNames);
                    Path target = libDirectory.resolve(fileName).normalize();
                    if (!target.startsWith(libDirectory)) {
                        throw new IOException("Unsafe library output path: " + fileName);
                    }
                    try (InputStream input = jarFile.getInputStream(entry)) {
                        Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    copiedFiles.add(projectRoot.relativize(target).toString()
                            .replace(target.getFileSystem().getSeparator(), "/"));
                }
            }
        }
        copiedFiles.sort(String::compareTo);
        return List.copyOf(copiedFiles);
    }

    private static String uniqueFileName(String entryName, Set<String> usedNames) {
        String baseName = entryName.substring(entryName.lastIndexOf('/') + 1);
        if (usedNames.add(baseName)) {
            return baseName;
        }
        String stem = baseName.substring(0, baseName.length() - ".jar".length());
        int suffix = 2;
        String candidate;
        do {
            candidate = stem + "-" + suffix++ + ".jar";
        } while (!usedNames.add(candidate));
        return candidate;
    }
}
