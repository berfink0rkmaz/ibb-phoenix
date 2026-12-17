package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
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
    private final ObjectMapper objectMapper =
            new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public JarAnalysisService(
            JarInspector jarInspector,
            JarClassAnalyzer jarClassAnalyzer,
            FrameworkDetector frameworkDetector,
            JarMetadataReader jarMetadataReader,
            LibraryCatalogProvider libraryCatalogProvider) {
        this.jarInspector = jarInspector;
        this.jarClassAnalyzer = jarClassAnalyzer;
        this.frameworkDetector = frameworkDetector;
        this.jarMetadataReader = jarMetadataReader;
        this.libraryCatalogProvider = libraryCatalogProvider;
    }

    /** Runs all local inspection stages and returns one combined report. */
    public JarAnalysisReport analyze(Path jarPath) throws IOException {
        JarContents contents = jarInspector.inspect(jarPath);
        List<ClassFileInfo> classes = jarClassAnalyzer.analyze(jarPath);
        List<DetectedLibrary> detectedLibraries = frameworkDetector.detect(classes);
        JarMetadata metadata = jarMetadataReader.read(jarPath);
        List<String> referencedPackages = classes.stream()
                .flatMap(classInfo -> classInfo.externalPackages().stream())
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();
        LibraryCatalogResult catalog = libraryCatalogProvider.listLibraries(jarPath, referencedPackages);
        return new JarAnalysisReport(
                contents, classes, detectedLibraries, metadata,
                catalog.mergedLibraries(), catalog.packageMatches(), List.of());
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
