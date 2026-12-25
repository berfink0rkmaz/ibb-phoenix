package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Generates pom.xml and local fallback JARs from a completed analysis report.
 *
 * <p>When the JAR carries its original pom.xml ({@code META-INF/maven/.../pom.xml}), that pom is
 * the base and is kept as it is. Maven resolves it ({@code mvn dependency:list}, through the
 * project's settings.xml, so from Artifactory only) and the result tells which of the JAR's
 * libraries the pom already brings in, directly or transitively. Only the others are added:
 * found ones as Maven dependencies, the rest from lib/. Without an original pom, or when it cannot
 * be read, pom.xml is built from the analysis as before. When Maven cannot resolve it (for example
 * a library the repository does not give out), the original pom is still kept and the report says
 * that the libraries could not be checked.
 */
@Component
public class MavenProjectDescriptorGenerator {
    /** versionSource of a library whose version Maven took from the original pom. */
    static final String SOURCE_ORIGINAL_POM = "orijinal pom.xml (Maven çözümü)";

    private final MavenPomGenerator pomGenerator;
    private final MissingLibraryExtractor missingLibraryExtractor;
    private final DeclaredVersionReader declaredVersionReader;
    private final DependencyLister dependencyLister;

    /** Always builds pom.xml from the analysis; the original pom is not used. */
    public MavenProjectDescriptorGenerator(
            MavenPomGenerator pomGenerator, MissingLibraryExtractor missingLibraryExtractor) {
        this(pomGenerator, missingLibraryExtractor, null, null);
    }

    @Autowired
    public MavenProjectDescriptorGenerator(
            MavenPomGenerator pomGenerator,
            MissingLibraryExtractor missingLibraryExtractor,
            DeclaredVersionReader declaredVersionReader,
            DependencyLister dependencyLister) {
        this.pomGenerator = pomGenerator;
        this.missingLibraryExtractor = missingLibraryExtractor;
        this.declaredVersionReader = declaredVersionReader;
        this.dependencyLister = dependencyLister;
    }

    /** The descriptor, and the analysis report with what Maven learned from the original pom. */
    public record Result(ProjectDescriptor descriptor, JarAnalysisReport report) { }

    /** Writes Maven dependencies for found artifacts and copies every other nested JAR into lib/. */
    public ProjectDescriptor generate(
            Path sourceJar, JarAnalysisReport report, Path projectDirectory) throws IOException {
        return generateWithReport(sourceJar, report, projectDirectory).descriptor();
    }

    /**
     * Same as {@link #generate}; also returns the report, whose library list is updated when the
     * original pom was used. settings.xml must already be in the project, Maven reads it.
     */
    public Result generateWithReport(
            Path sourceJar, JarAnalysisReport report, Path projectDirectory) throws IOException {
        if (sourceJar == null || !Files.isRegularFile(sourceJar)) {
            throw new IOException("JAR file does not exist: " + sourceJar);
        }
        if (declaredVersionReader != null && dependencyLister != null) {
            Optional<DeclaredVersionReader.ApplicationPom> original =
                    declaredVersionReader.readApplicationPom(sourceJar, report.mavenMetadata());
            if (original.isPresent()) {
                String failure;
                try {
                    return fromOriginalPom(sourceJar, report, projectDirectory, original.get());
                } catch (IOException exception) {
                    failure = "orijinal pom okunamadı (" + exception.getMessage() + ").";
                }
                ManualReviewItem note = new ManualReviewItem("pom.xml", "JAR'daki orijinal pom.xml ("
                        + original.get().entryName() + ") kullanılamadı: " + failure
                        + " pom.xml analizden üretildi.");
                return new Result(generated(sourceJar, report, projectDirectory,
                        ProjectDescriptor.PomSource.GENERATED_AFTER_ORIGINAL_FAILED,
                        original.get().entryName(), List.of(note)), report);
            }
        }
        return new Result(generated(sourceJar, report, projectDirectory,
                ProjectDescriptor.PomSource.GENERATED, null, List.of()), report);
    }

    private ProjectDescriptor generated(Path sourceJar, JarAnalysisReport report, Path projectDirectory,
            ProjectDescriptor.PomSource source, String originalEntry, List<ManualReviewItem> notes) throws IOException {
        var copiedLibraries = missingLibraryExtractor.copyToLib(
                sourceJar, projectDirectory, report.libraryCatalog());
        PomGenerationResult pom = pomGenerator.generate(projectDirectory, report, copiedLibraries);
        return new ProjectDescriptor(pom.pomFile(), pom.javaRelease(), pom.declaredDependencies(),
                copiedLibraries, source, originalEntry, notes);
    }

    /**
     * Uses the original pom as the base. Throws only when the pom itself cannot be read; when Maven
     * cannot resolve it, the pom is kept without the check against the JAR's libraries.
     */
    private Result fromOriginalPom(Path sourceJar, JarAnalysisReport report, Path projectDirectory,
            DeclaredVersionReader.ApplicationPom original) throws IOException {
        MavenPomGenerator.OriginalPomResult written =
                pomGenerator.writeOriginal(projectDirectory, original.bytes(), newestClassRelease(report));

        DependencyLister.Result listed;
        try {
            listed = dependencyLister.list(projectDirectory, written.javaRelease());
        } catch (IOException exception) {
            listed = DependencyLister.Result.failed(exception.getMessage());
        }
        if (!listed.successful()) {
            // The original pom is still the most reliable description of the project, so it is
            // kept; only the check against the JAR's libraries cannot be done.
            List<ManualReviewItem> notes = new ArrayList<>(written.notes());
            notes.add(new ManualReviewItem("pom.xml", "Orijinal pom.xml korundu ancak dependency:list"
                    + " çözülemediği için eksik bağımlılık kontrolü yapılamadı (" + listed.failure() + ")."
                    + " JAR'daki kütüphanelerden hiçbiri pom'a eklenmedi ve lib/'e kopyalanmadı."));
            ProjectDescriptor descriptor = new ProjectDescriptor(written.pomFile(), written.javaRelease(),
                    List.of(), List.of(), ProjectDescriptor.PomSource.ORIGINAL_UNCHECKED,
                    original.entryName(), notes);
            return new Result(descriptor, report);
        }
        Map<String, DependencyLister.ResolvedDependency> byFileName = new HashMap<>();
        Map<String, DependencyLister.ResolvedDependency> byGroupArtifact = new HashMap<>();
        Map<String, DependencyLister.ResolvedDependency> byArtifactId = new HashMap<>();
        for (DependencyLister.ResolvedDependency dependency : listed.dependencies()) {
            byFileName.putIfAbsent(dependency.fileName(), dependency);
            byGroupArtifact.putIfAbsent(dependency.groupArtifact(), dependency);
            byArtifactId.putIfAbsent(dependency.artifactId(), dependency);
        }

        List<ManualReviewItem> notes = new ArrayList<>(written.notes());
        List<LibraryCatalogEntry> catalog = new ArrayList<>();
        Map<String, MavenPomGenerator.AddedDependency> addedMaven = new LinkedHashMap<>();
        Set<String> toLib = new HashSet<>();

        for (LibraryCatalogEntry entry : report.libraryCatalog()) {
            if (entry.jarEntries().isEmpty()) {
                // Known only from the packages the classes import (a thin JAR).
                DependencyLister.ResolvedDependency resolved = entry.groupId() == null ? null
                        : byGroupArtifact.get(entry.groupId() + ":" + entry.artifactId());
                if (resolved != null) {
                    catalog.add(resolvedEntry(entry, resolved, entry.artifactPresence() == ArtifactPresence.FOUND
                            && entry.versionSource() != null ? entry.versionSource() : SOURCE_ORIGINAL_POM));
                    continue;
                }
                catalog.add(entry);
                if (entry.artifactPresence() == ArtifactPresence.FOUND && hasText(entry.version())) {
                    addedMaven.putIfAbsent(entry.groupId() + ":" + entry.artifactId(),
                            new MavenPomGenerator.AddedDependency(
                                    entry.groupId(), entry.artifactId(), entry.version(), null));
                }
                continue;
            }
            // spring-boot-maven-plugin adds these itself when the project is packaged.
            if (entry.jarEntries().stream().allMatch(MavenProjectDescriptorGenerator::isBootTool)) {
                continue;
            }
            DependencyLister.ResolvedDependency resolved = null;
            boolean allCovered = true;
            for (String jarEntry : entry.jarEntries()) {
                DependencyLister.ResolvedDependency match = byFileName.get(fileName(jarEntry));
                if (match == null) {
                    allCovered = false;
                } else if (resolved == null) {
                    resolved = match;
                }
            }
            if (allCovered && resolved != null) {
                catalog.add(resolvedEntry(entry, resolved, entry.versionSource()));
                continue;
            }
            catalog.add(entry);
            DependencyLister.ResolvedDependency other = entry.groupId() != null
                    ? byGroupArtifact.get(entry.groupId() + ":" + entry.artifactId())
                    : byArtifactId.get(entry.artifactId());
            if (other != null && entry.version() != null && !other.version().equals(entry.version())) {
                notes.add(new ManualReviewItem(String.join(", ", entry.jarEntries()), "Orijinal pom "
                        + other.groupArtifact() + ":" + other.version() + " getiriyor, JAR'da ise "
                        + entry.version() + " var. JAR'daki sürüm pom'a eklendi; hangisinin gerektiğini kontrol edin."));
            }
            if (entry.artifactPresence() == ArtifactPresence.FOUND && hasText(entry.groupId())
                    && hasText(entry.version())) {
                addedMaven.putIfAbsent(entry.groupId() + ":" + entry.artifactId(),
                        new MavenPomGenerator.AddedDependency(entry.groupId(), entry.artifactId(), entry.version(), null));
            } else {
                toLib.addAll(entry.jarEntries());
            }
        }

        JarAnalysisReport updated = report.withLibraryCatalog(catalog);
        List<String> copied = missingLibraryExtractor.copyToLib(sourceJar, projectDirectory, catalog, toLib::contains);
        List<MavenPomGenerator.AddedDependency> added = new ArrayList<>(addedMaven.values());
        copied.forEach(path -> added.add(MavenPomGenerator.localLibrary(path)));
        pomGenerator.appendToOriginal(written.pomFile(), added);

        List<String> declared = new ArrayList<>();
        listed.dependencies().stream()
                .filter(dependency -> !"test".equals(dependency.scope()))
                .map(dependency -> dependency.groupArtifact() + ":" + dependency.version())
                .forEach(declared::add);
        addedMaven.values().forEach(dependency ->
                declared.add(dependency.groupId() + ":" + dependency.artifactId() + ":" + dependency.version()));
        ProjectDescriptor descriptor = new ProjectDescriptor(written.pomFile(), written.javaRelease(),
                declared.stream().distinct().sorted().toList(), copied,
                ProjectDescriptor.PomSource.ORIGINAL, original.entryName(), notes);
        return new Result(descriptor, updated);
    }

    /** The catalog entry after Maven resolved it from Artifactory through the original pom. */
    private static LibraryCatalogEntry resolvedEntry(
            LibraryCatalogEntry entry, DependencyLister.ResolvedDependency resolved, String versionSource) {
        String source = versionSource != null && resolved.version().equals(entry.version())
                ? versionSource : SOURCE_ORIGINAL_POM;
        return new LibraryCatalogEntry(resolved.groupId(), resolved.artifactId(), resolved.version(),
                entry.jarEntries(), entry.classPackages(), ArtifactPresence.FOUND, entry.checkedUrls(),
                "Orijinal pom.xml üzerinden Maven tarafından Artifactory'den çözüldü", source);
    }

    /** Spring Boot's jarmode JARs (layertools, tools) are packaging tools, not dependencies. */
    static boolean isBootTool(String jarEntry) {
        return fileName(jarEntry).startsWith("spring-boot-jarmode-");
    }

    private static String fileName(String jarEntry) {
        return jarEntry.substring(jarEntry.lastIndexOf('/') + 1);
    }

    private static int newestClassRelease(JarAnalysisReport report) {
        return report.classes().stream().mapToInt(ClassFileInfo::classFileMajorVersion).max().orElse(52) - 44;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
