package tr.ibb.phoenix.analysis;

import java.nio.file.Path;
import java.util.List;

/**
 * Summarizes the Maven descriptor and fallback libraries written for a recovered JAR.
 *
 * @param pomSource        whether pom.xml is the JAR's original pom or was generated
 * @param originalPomEntry the JAR entry of the original pom, when the JAR has one
 * @param pomNotes         what the report should say about pom.xml (Java level, fallback reason...)
 */
public record ProjectDescriptor(
        Path pomFile,
        int javaRelease,
        List<String> declaredDependencies,
        List<String> copiedLibraries,
        PomSource pomSource,
        String originalPomEntry,
        List<ManualReviewItem> pomNotes) {

    /** Where pom.xml came from. */
    public enum PomSource {
        /** The JAR's original pom.xml, with only the missing libraries added. */
        ORIGINAL,
        /** Built from the analysis, because the JAR has no pom.xml of its own. */
        GENERATED,
        /**
         * The JAR's original pom.xml, kept as it is, but Maven could not resolve it, so nothing was
         * checked against the JAR's libraries and nothing was added.
         */
        ORIGINAL_UNCHECKED,
        /** Built from the analysis, because the JAR's pom.xml could not be read. */
        GENERATED_AFTER_ORIGINAL_FAILED
    }

    /** A generated pom, as before the original pom was used. */
    public ProjectDescriptor(
            Path pomFile, int javaRelease, List<String> declaredDependencies, List<String> copiedLibraries) {
        this(pomFile, javaRelease, declaredDependencies, copiedLibraries, PomSource.GENERATED, null, List.of());
    }

    public ProjectDescriptor {
        declaredDependencies = List.copyOf(declaredDependencies);
        copiedLibraries = List.copyOf(copiedLibraries);
        pomSource = pomSource == null ? PomSource.GENERATED : pomSource;
        pomNotes = List.copyOf(pomNotes);
    }
}
