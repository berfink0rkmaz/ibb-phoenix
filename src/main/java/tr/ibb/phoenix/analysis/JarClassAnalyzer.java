package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Finds class entries in a JAR and delegates each bytecode file to ClassFileAnalyzer.
 */
@Component
public class JarClassAnalyzer {
    private final ClassFileAnalyzer classFileAnalyzer;

    public JarClassAnalyzer(ClassFileAnalyzer classFileAnalyzer) {
        this.classFileAnalyzer = classFileAnalyzer;
    }

    /** Analyzes every .class entry and returns its extracted metadata. */
    public List<ClassFileInfo> analyze(Path jarPath) throws IOException {
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            throw new IOException("JAR file does not exist: " + jarPath);
        }

        List<ClassFileInfo> classFiles = new ArrayList<>();
        try (JarFile jarFile = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".class")) {
                    continue;
                }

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
