package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.ApplicationClassEntry;
import tr.ibb.phoenix.archive.ApplicationClassLocator;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Finds the application classes in a JAR and delegates each bytecode file to ClassFileAnalyzer.
 */
@Component
public class JarClassAnalyzer {
    private final ClassFileAnalyzer classFileAnalyzer;

    public JarClassAnalyzer(ClassFileAnalyzer classFileAnalyzer) {
        this.classFileAnalyzer = classFileAnalyzer;
    }

    /**
     * Analyzes the application's own classes and returns their metadata. Spring Boot launcher
     * classes and Java-version-specific copies are left out (see {@link ApplicationClassLocator}),
     * so library detection and the Java version reflect only the developer's code.
     */
    public List<ClassFileInfo> analyze(Path jarPath) throws IOException {
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            throw new IOException("JAR file does not exist: " + jarPath);
        }

        List<ClassFileInfo> classFiles = new ArrayList<>();
        try (JarFile jarFile = new JarFile(jarPath.toFile())) {
            for (ApplicationClassEntry applicationClass : ApplicationClassLocator.locate(jarFile).classes()) {
                JarEntry entry = jarFile.getJarEntry(applicationClass.jarEntry());
                try (InputStream input = jarFile.getInputStream(entry)) {
                    byte[] classBytes = input.readAllBytes();
                    classFiles.add(classFileAnalyzer.analyze(classBytes));
                } catch (RuntimeException exception) {
                    throw new IOException(
                            "Could not analyze class entry: " + entry.getName(),
                            exception);
                }
            }
        }

        classFiles.sort((left, right) -> left.className().compareTo(right.className()));
        return Collections.unmodifiableList(classFiles);
    }
}
