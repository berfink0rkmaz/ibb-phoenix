package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Generates pom.xml and local fallback JARs from a completed analysis report. */
@Component
public class MavenProjectDescriptorGenerator {
    private final MavenPomGenerator pomGenerator;
    private final MissingLibraryExtractor missingLibraryExtractor;

    public MavenProjectDescriptorGenerator(
            MavenPomGenerator pomGenerator, MissingLibraryExtractor missingLibraryExtractor) {
        this.pomGenerator = pomGenerator;
        this.missingLibraryExtractor = missingLibraryExtractor;
    }

    /** Writes Maven dependencies for found artifacts and copies every other nested JAR into lib/. */
    public ProjectDescriptor generate(
            Path sourceJar, JarAnalysisReport report, Path projectDirectory) throws IOException {
        if (sourceJar == null || !Files.isRegularFile(sourceJar)) {
            throw new IOException("JAR file does not exist: " + sourceJar);
        }
        var copiedLibraries = missingLibraryExtractor.copyToLib(
                sourceJar, projectDirectory, report.libraryCatalog());
        PomGenerationResult pom = pomGenerator.generate(projectDirectory, report, copiedLibraries);
        return new ProjectDescriptor(
                pom.pomFile(), pom.javaRelease(), pom.declaredDependencies(), copiedLibraries);
    }
}
