package tr.ibb.phoenix.analysis;

import tr.ibb.phoenix.archive.JarContents;
import tr.ibb.phoenix.archive.JarMetadata;
import tr.ibb.phoenix.decompile.DecompilationError;

import java.util.List;

/**
 * Combines JAR analysis data, package matches and any decompilation errors.
 */
public record JarAnalysisReport(
        JarContents jarContents,
        List<ClassFileInfo> classes,
        List<DetectedLibrary> detectedLibraries,
        JarMetadata mavenMetadata,
        List<LibraryCatalogEntry> libraryCatalog,
        List<PackageLibraryMatch> packageLibraryMatches,
        List<DecompilationError> decompilationErrors,
        List<UnreadableClass> unreadableClasses) {

    /** Creates a report in which every class could be read. */
    public JarAnalysisReport(
            JarContents jarContents,
            List<ClassFileInfo> classes,
            List<DetectedLibrary> detectedLibraries,
            JarMetadata mavenMetadata,
            List<LibraryCatalogEntry> libraryCatalog,
            List<PackageLibraryMatch> packageLibraryMatches,
            List<DecompilationError> decompilationErrors) {
        this(jarContents, classes, detectedLibraries, mavenMetadata,
                libraryCatalog, packageLibraryMatches, decompilationErrors, List.of());
    }

    /** Creates an analysis-only report before decompilation has run. */
    public JarAnalysisReport(
            JarContents jarContents,
            List<ClassFileInfo> classes,
            List<DetectedLibrary> detectedLibraries,
            JarMetadata mavenMetadata,
            List<LibraryCatalogEntry> libraryCatalog) {
        this(jarContents, classes, detectedLibraries, mavenMetadata,
                libraryCatalog, List.of(), List.of());
    }

    /** Preserves the earlier report constructor for callers that only have diagnostics. */
    public JarAnalysisReport(
            JarContents jarContents,
            List<ClassFileInfo> classes,
            List<DetectedLibrary> detectedLibraries,
            JarMetadata mavenMetadata,
            List<LibraryCatalogEntry> libraryCatalog,
            List<DecompilationError> decompilationErrors) {
        this(jarContents, classes, detectedLibraries, mavenMetadata,
                libraryCatalog, List.of(), decompilationErrors);
    }

    public JarAnalysisReport {
        classes = List.copyOf(classes);
        detectedLibraries = List.copyOf(detectedLibraries);
        libraryCatalog = List.copyOf(libraryCatalog);
        packageLibraryMatches = List.copyOf(packageLibraryMatches);
        decompilationErrors = List.copyOf(decompilationErrors);
        unreadableClasses = List.copyOf(unreadableClasses);
    }

    /** Returns this report with the errors recorded by the selected decompiler. */
    public JarAnalysisReport withDecompilationErrors(List<DecompilationError> errors) {
        return new JarAnalysisReport(
                jarContents, classes, detectedLibraries, mavenMetadata,
                libraryCatalog, packageLibraryMatches, errors, unreadableClasses);
    }

    /** Returns this report with an updated library list, e.g. after Maven resolved the original pom. */
    public JarAnalysisReport withLibraryCatalog(List<LibraryCatalogEntry> catalog) {
        return new JarAnalysisReport(
                jarContents, classes, detectedLibraries, mavenMetadata,
                catalog, packageLibraryMatches, decompilationErrors, unreadableClasses);
    }
}
