package tr.ibb.phoenix.decompile;

import tr.ibb.phoenix.archive.ApplicationClassEntry;
import tr.ibb.phoenix.archive.ApplicationClassLocator;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

/**
 * Temporary files for one decompiler run, removed by {@link #close()}.
 *
 * <p>The decompiler gets a small JAR with only the application classes (inner classes included,
 * so every outer class can be rebuilt completely), stored under their package paths. The
 * libraries from {@code BOOT-INF/lib} and {@code WEB-INF/lib} are extracted next to it and passed
 * as references only, so generic types and lambdas that use library types are resolved without
 * decompiling the libraries. Use it with try-with-resources:
 *
 * <pre>{@code
 * try (DecompilationWorkspace workspace = DecompilationWorkspace.prepare(jar)) {
 *     decompiler.decompile(workspace.input(), outputDirectory);
 * }
 * }</pre>
 */
public final class DecompilationWorkspace implements AutoCloseable {
    private final Path directory;
    private final DecompilationInput input;

    private DecompilationWorkspace(Path directory, DecompilationInput input) {
        this.directory = directory;
        this.input = input;
    }

    public static DecompilationWorkspace prepare(Path sourceJar) throws IOException {
        Path directory = Files.createTempDirectory("phoenix-decompile-");
        try {
            Path classesJar = directory.resolve("classes.jar");
            List<Path> libraries;
            try (JarFile jar = new JarFile(sourceJar.toFile())) {
                writeApplicationClasses(jar, classesJar);
                libraries = extractLibraries(jar, directory.resolve("lib"));
            }
            return new DecompilationWorkspace(directory, new DecompilationInput(
                    classesJar, libraries, sourceJar.getFileName().toString()));
        } catch (IOException | RuntimeException failure) {
            deleteRecursively(directory);
            throw failure;
        }
    }

    public DecompilationInput input() {
        return input;
    }

    /** Deletes every temporary file of this run. */
    @Override
    public void close() {
        deleteRecursively(directory);
    }

    private static void writeApplicationClasses(JarFile jar, Path classesJar) throws IOException {
        try (OutputStream file = Files.newOutputStream(classesJar);
             JarOutputStream output = new JarOutputStream(file)) {
            // The locator keeps one entry per path, so the mini-JAR never gets a duplicate entry.
            for (ApplicationClassEntry applicationClass : ApplicationClassLocator.locate(jar).classes()) {
                output.putNextEntry(new JarEntry(applicationClass.path()));
                try (InputStream input = jar.getInputStream(jar.getJarEntry(applicationClass.jarEntry()))) {
                    input.transferTo(output);
                }
                output.closeEntry();
            }
        }
    }

    private static List<Path> extractLibraries(JarFile jar, Path libDirectory) throws IOException {
        List<JarEntry> libraryEntries = Collections.list(jar.entries()).stream()
                .filter(entry -> !entry.isDirectory())
                .filter(entry -> entry.getName().endsWith(".jar"))
                .filter(entry -> entry.getName().startsWith("BOOT-INF/lib/")
                        || entry.getName().startsWith("WEB-INF/lib/"))
                .toList();
        if (libraryEntries.isEmpty()) {
            return List.of();
        }
        Files.createDirectories(libDirectory);
        List<Path> libraries = new ArrayList<>();
        Set<String> usedNames = new HashSet<>();
        for (JarEntry entry : libraryEntries) {
            // Only the file name is used, so an entry such as "BOOT-INF/lib/../../x.jar" cannot
            // write outside the temporary folder.
            String fileName = uniqueName(entry.getName().substring(entry.getName().lastIndexOf('/') + 1), usedNames);
            Path target = libDirectory.resolve(fileName);
            try (InputStream input = jar.getInputStream(entry)) {
                Files.copy(input, target);
            }
            libraries.add(target);
        }
        return libraries;
    }

    private static String uniqueName(String fileName, Set<String> usedNames) {
        String candidate = fileName.isBlank() || fileName.equals(".jar") ? "library.jar" : fileName;
        String stem = candidate.substring(0, candidate.length() - ".jar".length());
        int suffix = 2;
        while (!usedNames.add(candidate)) {
            candidate = stem + "-" + suffix++ + ".jar";
        }
        return candidate;
    }

    private static void deleteRecursively(Path directory) {
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // A leftover temporary file must not turn a finished run into an error.
                }
            });
        } catch (IOException ignored) {
            // Same as above.
        }
    }
}
