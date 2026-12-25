package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.ApplicationClassEntry;
import tr.ibb.phoenix.decompile.DecompilationError;
import tr.ibb.phoenix.decompile.DecompilationResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Creates the final report from analysis, decompilation and Maven results. */
@Component
public class ProjectSummaryReportGenerator {
    private final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public ProjectSummaryReport generate(
            Path projectRoot,
            JarAnalysisReport analysis,
            DecompilationResult decompilation,
            MavenBuildResult build) throws IOException {
        return generate(projectRoot, analysis, decompilation, build, null);
    }

    /** Also reports where pom.xml came from and the notes written while making it. */
    public ProjectSummaryReport generate(
            Path projectRoot,
            JarAnalysisReport analysis,
            DecompilationResult decompilation,
            MavenBuildResult build,
            ProjectDescriptor descriptor) throws IOException {
        boolean originalPom = descriptor != null && (descriptor.pomSource() == ProjectDescriptor.PomSource.ORIGINAL
                || descriptor.pomSource() == ProjectDescriptor.PomSource.ORIGINAL_UNCHECKED);
        // Which nested JARs really went to lib/. Without a descriptor every JAR that is not FOUND did.
        Set<String> copiedFiles = descriptor == null ? null : descriptor.copiedLibraries().stream()
                .map(path -> path.substring(path.lastIndexOf('/') + 1))
                .collect(Collectors.toSet());
        Path normalizedRoot = projectRoot.toAbsolutePath().normalize();
        // javac usually writes no .class file at all when any file has an error, so after a failed
        // build the .class files cannot tell which classes were fine. The compiler diagnostics can:
        // a class is error-free when its source file exists and no diagnostic points to that file.
        boolean buildSucceeded = build.successful();
        // Errors are only trusted when every one of them points into the project. An absolute path
        // means a file could not be matched to the project, so no class may be called error-free.
        boolean errorsLocated = !buildSucceeded && !build.compilationErrors().isEmpty()
                && build.compilationErrors().stream()
                        .noneMatch(error -> isAbsoluteOrUnreadable(error.file()));
        Set<String> filesWithErrors = build.compilationErrors().stream()
                .map(MavenCompilationError::file)
                .collect(Collectors.toSet());
        List<String> compiledClassNames = new ArrayList<>();
        List<String> classesNotCompiled = new ArrayList<>();
        List<String> classesWithoutSource = new ArrayList<>();
        // Unreadable classes are counted too: skipping them during analysis must not make the
        // totals look better than they are.
        List<String> classNames = Stream.concat(
                        analysis.classes().stream().map(ClassFileInfo::className),
                        analysis.unreadableClasses().stream().map(UnreadableClass::className))
                .distinct()
                .sorted()
                .toList();
        for (String className : classNames) {
            // Only classes a developer counts: Foo$1, package-info and module-info are part of
            // other files, so counting them would inflate both totals.
            if (!ApplicationClassEntry.isTopLevelClassName(className)) {
                continue;
            }
            String sourceFile = sourceFileOf(className);
            boolean sourceExists = Files.isRegularFile(normalizedRoot.resolve(sourceFile));
            boolean errorFree;
            if (buildSucceeded) {
                errorFree = Files.isRegularFile(normalizedRoot.resolve("target/classes")
                        .resolve(className.replace('.', '/') + ".class"));
            } else if (errorsLocated) {
                errorFree = sourceExists && !filesWithErrors.contains(sourceFile);
            } else {
                // The build stopped before compiling (timeout, Maven missing, dependency download
                // failed); nothing is known about individual classes.
                errorFree = false;
            }
            if (errorFree) {
                compiledClassNames.add(className);
            } else {
                classesNotCompiled.add(className);
                if (!sourceExists) {
                    classesWithoutSource.add(className);
                }
            }
        }

        List<String> notFound = analysis.libraryCatalog().stream()
                .filter(library -> library.artifactPresence() == ArtifactPresence.NOT_FOUND)
                .map(ProjectSummaryReportGenerator::libraryLabel)
                .distinct()
                .sorted()
                .toList();
        List<String> unverified = analysis.libraryCatalog().stream()
                .filter(library -> library.artifactPresence() == ArtifactPresence.UNKNOWN)
                .map(ProjectSummaryReportGenerator::libraryLabel)
                .distinct()
                .sorted()
                .toList();

        List<ManualReviewItem> manualActions = new ArrayList<>();
        for (UnreadableClass unreadable : analysis.unreadableClasses()) {
            manualActions.add(new ManualReviewItem(unreadable.jarEntry(),
                    "Sınıf dosyası okunamadı, bozuk olabilir; analizde atlandı (" + unreadable.reason() + ")."));
        }
        // The pom uses the highest class version, so the note compares the same value.
        ClassFileInfo newestClass = analysis.classes().stream()
                .max(Comparator.comparingInt(ClassFileInfo::classFileMajorVersion)).orElse(null);
        if (descriptor != null) {
            manualActions.addAll(descriptor.pomNotes());
        }
        // With the original pom, its own Java level is used, so the raised release does not apply.
        if (!originalPom && newestClass != null
                && newestClass.classFileMajorVersion() - 44 < MavenPomGenerator.MINIMUM_JAVA_RELEASE) {
            manualActions.add(new ManualReviewItem("pom.xml",
                    "JAR " + newestClass.javaVersion() + " hedefiyle derlenmiş; güncel JDK'lar Java "
                            + MavenPomGenerator.MINIMUM_JAVA_RELEASE + "'den eski hedefleri desteklemediği için"
                            + " proje Java " + MavenPomGenerator.MINIMUM_JAVA_RELEASE
                            + " hedefiyle derleniyor. Derleme hataları bu farktan kaynaklanabilir."));
        }
        for (DecompilationError error : decompilation.errors()) {
            manualActions.add(new ManualReviewItem(error.entryName(), error.message()));
        }
        for (MavenCompilationError error : build.compilationErrors()) {
            String location = error.file() + ":" + error.line()
                    + (error.column() == null ? "" : ":" + error.column());
            manualActions.add(new ManualReviewItem(location, error.message()));
        }
        for (LibraryCatalogEntry library : analysis.libraryCatalog()) {
            if (library.artifactPresence() != ArtifactPresence.NOT_FOUND) {
                continue;
            }
            String label = libraryLabel(library);
            if (manualActions.stream().anyMatch(item -> item.item().equals(label))) {
                continue;
            }
            // Only a nested JAR can be copied; a library known from its packages has no JAR file.
            manualActions.add(new ManualReviewItem(label, library.jarEntries().isEmpty()
                    ? "Artifactory'de bulunamadı; JAR dosyası elimizde olmadığı için lib/'e kopyalanamadı."
                            + " Kütüphaneyi depoya ekleyin veya pom.xml'e elle ekleyin."
                    : copiedFiles != null && library.jarEntries().stream().noneMatch(entry ->
                            copiedFiles.contains(entry.substring(entry.lastIndexOf('/') + 1)))
                    ? "Artifactory'de bulunamadı; JAR lib/'e kopyalanmadı, pom.xml orijinal pom olarak bırakıldı."
                            + " Kütüphaneyi depoya ekleyin."
                    : "Artifactory'de bulunamadı; lib/ içindeki JAR'ı doğrulayın veya depoya ekleyin."));
        }
        Map<String, String> unverifiedReasons = new TreeMap<>();
        for (LibraryCatalogEntry library : analysis.libraryCatalog()) {
            if (library.artifactPresence() == ArtifactPresence.UNKNOWN) {
                unverifiedReasons.putIfAbsent(libraryLabel(library), unverifiedReason(library, copiedFiles));
            }
        }
        unverifiedReasons.forEach((library, reason) -> manualActions.add(new ManualReviewItem(library, reason)));
        List<String> skippedVersioned = analysis.jarContents().skippedVersionedClasses();
        if (!skippedVersioned.isEmpty()) {
            manualActions.add(new ManualReviewItem("META-INF/versions",
                    skippedVersioned.size() + " sınıf kopyası belirli Java sürümlerine özel olduğu için"
                            + " projeye alınmadı; gerekirse elle ekleyin."));
        }
        if (!build.successful() && build.compilationErrors().isEmpty()) {
            manualActions.add(new ManualReviewItem("Maven derlemesi",
                    "Derleme " + build.status() + " durumuyla bitti; Maven çıktısını inceleyin."));
        }
        for (String className : classesWithoutSource) {
            manualActions.add(new ManualReviewItem(className,
                    "Kaynak dosya üretilemedi; decompile hatalarını kontrol edin."));
        }

        int totalClasses = compiledClassNames.size() + classesNotCompiled.size();
        return new ProjectSummaryReport(
                totalClasses,
                compiledClassNames.size(),
                compiledClassNames,
                classesNotCompiled,
                notFound,
                unverified,
                manualActions,
                build.status(),
                compilationSummary(build, errorsLocated, totalClasses,
                        compiledClassNames.size(), classesNotCompiled.size(),
                        notFound.size() + unverified.size()),
                analysis.libraryCatalog().stream()
                        .filter(LibraryVersionResolver::versionCompletedByResolver)
                        .map(library -> libraryLabel(library) + " (kaynak: " + library.versionSource() + ")")
                        .distinct()
                        .sorted()
                        .toList(),
                pomSourceText(descriptor),
                build.buildJdk());
    }

    /** One line on where pom.xml came from; null for callers that do not pass a descriptor. */
    static String pomSourceText(ProjectDescriptor descriptor) {
        if (descriptor == null) {
            return null;
        }
        return switch (descriptor.pomSource()) {
            case ORIGINAL -> "JAR'daki orijinal pom.xml (" + descriptor.originalPomEntry()
                    + "); yalnızca onun getirmediği kütüphaneler eklendi";
            case ORIGINAL_UNCHECKED -> "JAR'daki orijinal pom.xml (" + descriptor.originalPomEntry()
                    + "); Maven çözemediği için eksik bağımlılık kontrolü yapılamadı";
            case GENERATED -> "analizden üretildi (JAR'da orijinal pom.xml yok)";
            case GENERATED_AFTER_ORIGINAL_FAILED -> "analizden üretildi (orijinal pom.xml "
                    + descriptor.originalPomEntry() + " okunamadı)";
        };
    }

    /** The one-line result shown in bold at the top of summary-report.md. */
    static String compilationSummary(MavenBuildResult build, boolean errorsLocated,
            int total, int errorFree, int needsWork, int libraryIssues) {
        String classes;
        if (build.successful()) {
            classes = total + " sınıf bulundu; " + errorFree + " tanesi derlendi.";
        } else if (errorsLocated) {
            // "sınıfta" puts the suffix on the word, so no Turkish suffix is needed after a number.
            classes = total + " sınıf bulundu: " + errorFree + " sınıfta derleme hatası yok, "
                    + needsWork + " sınıf elle düzeltilmeli.";
        } else {
            classes = total + " sınıf bulundu; derleme tamamlanamadığı için (" + build.status()
                    + ") hiçbir sınıf doğrulanamadı.";
        }
        return libraryIssues == 0
                ? classes
                : classes + " Ayrıca " + libraryIssues + " kütüphane elle incelenmeli.";
    }

    /**
     * Separates a library that was never looked up (no Maven coordinate or version) from one the
     * repository was asked about but did not answer clearly (network error, timeout, 401, 500).
     */
    static String unverifiedReason(LibraryCatalogEntry library) {
        return unverifiedReason(library, null);
    }

    /** @param copiedFiles file names copied to lib/; null means every nested JAR that is not FOUND */
    static String unverifiedReason(LibraryCatalogEntry library, Set<String> copiedFiles) {
        String reason = lookupReason(library);
        if (library.jarEntries().isEmpty()) {
            return reason;
        }
        boolean copied = copiedFiles == null || library.jarEntries().stream()
                .anyMatch(entry -> copiedFiles.contains(entry.substring(entry.lastIndexOf('/') + 1)));
        return copied
                ? reason + " JAR lib/ klasörüne kopyalandı ve pom.xml'e system kapsamıyla eklendi."
                : reason + " JAR lib/'e kopyalanmadı; pom.xml orijinal pom olarak bırakıldı.";
    }

    private static String lookupReason(LibraryCatalogEntry library) {
        if (library.checkedUrls().isEmpty()) {
            if (library.gav() == null) {
                return "Maven koordinatı bulunamadı; depoda aranamadı. groupId ve artifactId'yi elle belirleyin.";
            }
            if (library.version() == null || library.version().isBlank()) {
                return "Sürümü bilinmediği için depoda aranamadı; sürümü elle belirleyin.";
            }
            return "Depoda aranamadı; koordinatları kontrol edin.";
        }
        String cause = library.detail() == null || library.detail().isBlank()
                ? "neden bilinmiyor" : library.detail();
        return "Depodan net cevap alınamadı (" + cause + "); depo erişimini kontrol edin.";
    }

    /** Inner classes such as Outer$Inner live in Outer.java. */
    private static String sourceFileOf(String className) {
        int innerClassSeparator = className.indexOf('$');
        String topLevel = innerClassSeparator < 0 ? className : className.substring(0, innerClassSeparator);
        return "src/main/java/" + topLevel.replace('.', '/') + ".java";
    }

    public void write(Path projectRoot, ProjectSummaryReport report) throws IOException {
        Path normalizedRoot = projectRoot.toAbsolutePath().normalize();
        objectMapper.writeValue(normalizedRoot.resolve("summary-report.json").toFile(), report);
        Files.writeString(normalizedRoot.resolve("summary-report.md"), report.toMarkdown());
    }

    private static String libraryLabel(LibraryCatalogEntry library) {
        String gav = library.gav();
        if (gav != null) {
            return gav;
        }
        if (!library.jarEntries().isEmpty()) {
            return String.join(", ", library.jarEntries());
        }
        return String.join(", ", library.classPackages());
    }

    /** A path the system cannot read (for example on another OS) counts as not inside the project. */
    private static boolean isAbsoluteOrUnreadable(String file) {
        try {
            return Path.of(file).isAbsolute();
        } catch (java.nio.file.InvalidPathException invalid) {
            return true;
        }
    }
}
