package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.ApplicationClassEntry;
import tr.ibb.phoenix.archive.ApplicationClassLocator;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

/**
 * Finds the application classes in a JAR and delegates each bytecode file to ClassFileAnalyzer.
 */
@Component
public class JarClassAnalyzer {
    private final ClassFileAnalyzer classFileAnalyzer;

    public JarClassAnalyzer(ClassFileAnalyzer classFileAnalyzer) {
        this.classFileAnalyzer = classFileAnalyzer;
    }

    /** Returns the metadata of every readable application class. */
    public List<ClassFileInfo> analyze(Path jarPath) throws IOException {
        return analyzeAll(jarPath).classes();
    }

    /**
     * Analyzes the application's own classes. Spring Boot launcher classes and
     * Java-version-specific copies are left out (see {@link ApplicationClassLocator}), so library
     * detection and the Java version reflect only the developer's code.
     *
     * <p>A class whose bytes cannot be parsed does not stop the analysis: it is skipped and
     * returned in {@link ClassAnalysisResult#unreadableClasses()} so the report can list it.
     */
    public ClassAnalysisResult analyzeAll(Path jarPath) throws IOException {
        if (jarPath == null || !Files.isRegularFile(jarPath)) {
            throw new IOException("JAR file does not exist: " + jarPath);
        }

        List<ClassFileInfo> classFiles = new ArrayList<>();
        List<UnreadableClass> unreadableClasses = new ArrayList<>();
        try (JarFile jarFile = new JarFile(jarPath.toFile())) {
            List<ApplicationClassEntry> applicationClasses = ApplicationClassLocator.locate(jarFile).classes();
            // Every class of the application, inner classes included, e.g. "com/app/service/UserService".
            // A reference to one of these is internal even when it is in a sibling package.
            Set<String> internalClasses = applicationClasses.stream()
                    .map(entry -> entry.path().substring(0, entry.path().length() - ".class".length()))
                    .collect(Collectors.toUnmodifiableSet());
            for (ApplicationClassEntry applicationClass : applicationClasses) {
                JarEntry entry = jarFile.getJarEntry(applicationClass.jarEntry());
                try (InputStream input = jarFile.getInputStream(entry)) {
                    classFiles.add(classFileAnalyzer.analyze(input.readAllBytes(), internalClasses));
                } catch (IOException | RuntimeException exception) {
                    // ASM reports damaged bytes as runtime exceptions; one bad class must not stop the rest.
                    unreadableClasses.add(new UnreadableClass(
                            applicationClass.className(), entry.getName(), describe(exception)));
                }
            }
        }

        classFiles.sort(Comparator.comparing(ClassFileInfo::className));
        unreadableClasses.sort(Comparator.comparing(UnreadableClass::className));
        return new ClassAnalysisResult(classFiles, unreadableClasses);
    }

    private static String describe(Exception exception) {
        String message = exception.getMessage();
        return exception.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
    }
}
