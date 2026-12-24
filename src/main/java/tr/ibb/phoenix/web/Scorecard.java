package tr.ibb.phoenix.web;

import tr.ibb.phoenix.analysis.ArtifactPresence;
import tr.ibb.phoenix.analysis.ClassFileInfo;
import tr.ibb.phoenix.analysis.DetectedLibrary;
import tr.ibb.phoenix.analysis.JarAnalysisReport;
import tr.ibb.phoenix.analysis.LibraryCatalogEntry;
import tr.ibb.phoenix.analysis.ProjectSummaryReport;
import tr.ibb.phoenix.analysis.RecoveredProjectResult;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * The four cards at the top of the studio: compilation ring, Java version, dependency bar and
 * detected technologies. Every compilation and library count is taken from the same
 * {@link ProjectSummaryReport} that is written to summary-report.md, so the cards and the
 * downloaded report always show the same numbers.
 *
 * @param compiled          false for a quick scan, which has no Maven build and no report
 * @param javaVersions      class count per Java version, newest version first
 * @param targetRelease     the Java release written into pom.xml, 0 for a quick scan
 * @param librariesFound    distinct libraries Artifactory confirmed
 */
public record Scorecard(
        boolean compiled,
        int compiledClasses,
        int totalClasses,
        String buildStatus,
        String compilationSummary,
        int manualActions,
        String mainJavaVersion,
        List<VersionCount> javaVersions,
        int targetRelease,
        int librariesFound,
        int librariesNotFound,
        int librariesUnverified,
        int librariesVersionCompleted,
        int librariesCopiedToLib,
        List<String> technologies) {

    public record VersionCount(String javaVersion, int classes) {
    }

    public Scorecard {
        javaVersions = List.copyOf(javaVersions);
        technologies = List.copyOf(technologies);
    }

    /** Share of classes that compiled, 0 to 100. */
    public int successRate() {
        return totalClasses == 0 ? 0 : Math.round(100f * compiledClasses / totalClasses);
    }

    public int librariesTotal() {
        return librariesFound + librariesNotFound + librariesUnverified;
    }

    /** Cards for a full recovery, built from its summary report. */
    public static Scorecard of(RecoveredProjectResult result) {
        ProjectSummaryReport summary = result.summaryReport();
        JarAnalysisReport analysis = result.analysisReport();
        List<VersionCount> versions = javaVersions(analysis);
        return new Scorecard(true,
                summary.compiledClasses(),
                summary.totalClasses(),
                summary.buildStatus().name(),
                summary.compilationSummary(),
                summary.manualActions().size(),
                mainVersion(versions),
                versions,
                result.descriptor().javaRelease(),
                foundLibraries(analysis),
                summary.librariesNotFound().size(),
                summary.librariesUnverified().size(),
                summary.librariesWithCompletedVersion().size(),
                result.descriptor().copiedLibraries().size(),
                technologies(analysis));
    }

    /** Cards for a quick scan: no compilation, libraries counted from the analysis alone. */
    public static Scorecard ofAnalysis(JarAnalysisReport analysis) {
        List<VersionCount> versions = javaVersions(analysis);
        return new Scorecard(false, 0, 0, null, null, 0,
                mainVersion(versions),
                versions,
                0,
                foundLibraries(analysis),
                countDistinct(analysis, ArtifactPresence.NOT_FOUND),
                countDistinct(analysis, ArtifactPresence.UNKNOWN),
                0,
                0,
                technologies(analysis));
    }

    private static List<VersionCount> javaVersions(JarAnalysisReport analysis) {
        Map<Integer, List<ClassFileInfo>> byMajor = new TreeMap<>(Comparator.reverseOrder());
        for (ClassFileInfo info : analysis.classes()) {
            byMajor.computeIfAbsent(info.classFileMajorVersion(), key -> new java.util.ArrayList<>()).add(info);
        }
        return byMajor.values().stream()
                .map(classes -> new VersionCount(classes.getFirst().javaVersion(), classes.size()))
                .toList();
    }

    /** The version most classes were compiled for; the newer one wins a tie. */
    private static String mainVersion(List<VersionCount> versions) {
        return versions.stream()
                .max(Comparator.comparingInt(VersionCount::classes))
                .map(VersionCount::javaVersion)
                .orElse("—");
    }

    private static int foundLibraries(JarAnalysisReport analysis) {
        return countDistinct(analysis, ArtifactPresence.FOUND);
    }

    private static int countDistinct(JarAnalysisReport analysis, ArtifactPresence presence) {
        return (int) analysis.libraryCatalog().stream()
                .filter(library -> library.artifactPresence() == presence)
                .map(Scorecard::label)
                .distinct()
                .count();
    }

    /** Same label rule as the summary report, so duplicates are counted the same way. */
    private static String label(LibraryCatalogEntry library) {
        if (library.gav() != null) {
            return library.gav();
        }
        if (!library.jarEntries().isEmpty()) {
            return String.join(", ", library.jarEntries());
        }
        return String.join(", ", library.classPackages());
    }

    private static List<String> technologies(JarAnalysisReport analysis) {
        return analysis.detectedLibraries().stream()
                .map(DetectedLibrary::name)
                .distinct()
                .sorted()
                .collect(Collectors.toList());
    }
}
