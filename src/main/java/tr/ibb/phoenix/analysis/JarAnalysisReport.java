package tr.ibb.phoenix.analysis;

import tr.ibb.phoenix.archive.JarContents;
import tr.ibb.phoenix.archive.JarMetadata;

import java.util.List;

/**
 * Combines the archive inventory, class analysis, detected libraries and JAR metadata.
 */
public record JarAnalysisReport(
        JarContents jarContents,
        List<ClassFileInfo> classes,
        List<DetectedLibrary> detectedLibraries,
        JarMetadata mavenMetadata) {

    public JarAnalysisReport {
        classes = List.copyOf(classes);
        detectedLibraries = List.copyOf(detectedLibraries);
    }
}
