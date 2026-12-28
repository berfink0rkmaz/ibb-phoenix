package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.JarContents;
import tr.ibb.phoenix.archive.JarInspector;
import tr.ibb.phoenix.archive.JarMetadata;
import tr.ibb.phoenix.archive.JarMetadataReader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * Runs the JAR inspection and analysis stages and combines their results.
 */
@Component
public class JarAnalysisService {
    private final JarInspector jarInspector;
    private final JarClassAnalyzer jarClassAnalyzer;
    private final FrameworkDetector frameworkDetector;
    private final JarMetadataReader jarMetadataReader;
    private final LibraryCatalogProvider libraryCatalogProvider;
    private final LibraryVersionResolver libraryVersionResolver;
    private final ObjectMapper objectMapper =
            new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    /** Creates a service that does not complete missing library versions (used by tests). */
    public JarAnalysisService(
            JarInspector jarInspector,
            JarClassAnalyzer jarClassAnalyzer,
            FrameworkDetector frameworkDetector,
            JarMetadataReader jarMetadataReader,
            LibraryCatalogProvider libraryCatalogProvider) {
        this(jarInspector, jarClassAnalyzer, frameworkDetector, jarMetadataReader, libraryCatalogProvider, null);
    }

    @Autowired
    public JarAnalysisService(
            JarInspector jarInspector,
            JarClassAnalyzer jarClassAnalyzer,
            FrameworkDetector frameworkDetector,
            JarMetadataReader jarMetadataReader,
            LibraryCatalogProvider libraryCatalogProvider,
            LibraryVersionResolver libraryVersionResolver) {
        this.jarInspector = jarInspector;
        this.jarClassAnalyzer = jarClassAnalyzer;
        this.frameworkDetector = frameworkDetector;
        this.jarMetadataReader = jarMetadataReader;
        this.libraryCatalogProvider = libraryCatalogProvider;
        this.libraryVersionResolver = libraryVersionResolver;
    }

    /** Runs all local inspection stages and returns one combined report. */
    public JarAnalysisReport analyze(Path jarPath) throws IOException {
        JarContents contents = jarInspector.inspect(jarPath);
        ClassAnalysisResult classAnalysis = jarClassAnalyzer.analyzeAll(jarPath);
        List<ClassFileInfo> classes = classAnalysis.classes();
        JarMetadata metadata = jarMetadataReader.read(jarPath);
        List<String> referencedPackages = classes.stream()
                .flatMap(classInfo -> classInfo.externalPackages().stream())
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        LibraryCatalogResult catalog = libraryCatalogProvider.listLibraries(jarPath, referencedPackages);
        // Libraries known only from package names get a version from the JAR's pom.xml,
        // Class-Path or a BOM, so that they can reach pom.xml.
        List<LibraryCatalogEntry> libraries = libraryVersionResolver == null
                ? catalog.mergedLibraries()
                : libraryVersionResolver.complete(jarPath, metadata, catalog.mergedLibraries());
        // Technologies come from the classes' imports and from the library list.
        List<DetectedLibrary> detectedLibraries = frameworkDetector.detect(classes, libraries);
        return new JarAnalysisReport(
                contents, classes, detectedLibraries, metadata,
                libraries, catalog.packageMatches(), List.of(),
                classAnalysis.unreadableClasses());
    }

    /** Serializes the combined analysis report as readable JSON. */
    public String analyzeAsJson(Path jarPath) throws IOException {
        return toJson(analyze(jarPath));
    }

    /** Serializes an existing report, including any decompilation errors attached to it. */
    public String toJson(JarAnalysisReport report) throws IOException {
        try {
            return objectMapper.writeValueAsString(report);
        } catch (JsonProcessingException exception) {
            throw new IOException("Could not serialize JAR analysis report as JSON", exception);
        }
    }
}
