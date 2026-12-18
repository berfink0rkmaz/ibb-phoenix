package tr.ibb.phoenix.analysis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Component;
import tr.ibb.phoenix.decompile.DecompilationError;
import tr.ibb.phoenix.decompile.DecompilationResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Creates the final report from analysis, decompilation and Maven results. */
@Component
public class ProjectSummaryReportGenerator {
    private final ObjectMapper objectMapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public ProjectSummaryReport generate(
            Path projectRoot,
            JarAnalysisReport analysis,
            DecompilationResult decompilation,
            MavenBuildResult build) throws IOException {
        Path normalizedRoot = projectRoot.toAbsolutePath().normalize();
        // javac usually writes no .class file at all when any file has an error, so after a failed
        // build the .class files cannot tell which classes were fine. The compiler diagnostics can:
        // a class is error-free when its source file exists and no diagnostic points to that file.
        boolean buildSucceeded = build.successful();
        // Errors are only trusted when every one of them points into the project. An absolute path
        // means a file could not be matched to the project, so no class may be called error-free.
        boolean errorsLocated = !buildSucceeded && !build.compilationErrors().isEmpty()
                && build.compilationErrors().stream()
                        .noneMatch(error -> Path.of(error.file()).isAbsolute());
        Set<String> filesWithErrors = build.compilationErrors().stream()
                .map(MavenCompilationError::file)
                .collect(Collectors.toSet());
        List<String> compiledClassNames = new ArrayList<>();
        List<String> classesNotCompiled = new ArrayList<>();
        List<String> classesWithoutSource = new ArrayList<>();
        for (ClassFileInfo classInfo : analysis.classes()) {
            String sourceFile = sourceFileOf(classInfo.className());
            boolean sourceExists = Files.isRegularFile(normalizedRoot.resolve(sourceFile));
            boolean errorFree;
            if (buildSucceeded) {
                errorFree = Files.isRegularFile(normalizedRoot.resolve("target/classes")
                        .resolve(classInfo.className().replace('.', '/') + ".class"));
            } else if (errorsLocated) {
                errorFree = sourceExists && !filesWithErrors.contains(sourceFile);
            } else {
                // The build stopped before compiling (timeout, Maven missing, dependency download
                // failed); nothing is known about individual classes.
                errorFree = false;
            }
            if (errorFree) {
                compiledClassNames.add(classInfo.className());
            } else {
                classesNotCompiled.add(classInfo.className());
                if (!sourceExists) {
                    classesWithoutSource.add(classInfo.className());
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
        for (DecompilationError error : decompilation.errors()) {
            manualActions.add(new ManualReviewItem(error.entryName(), error.message()));
        }
        for (MavenCompilationError error : build.compilationErrors()) {
            String location = error.file() + ":" + error.line()
                    + (error.column() == null ? "" : ":" + error.column());
            manualActions.add(new ManualReviewItem(location, error.message()));
        }
        for (String library : notFound) {
            manualActions.add(new ManualReviewItem(library,
                    "Artifactory'de bulunamadı; lib/ içindeki JAR'ı doğrulayın veya depoya ekleyin."));
        }
        for (String library : unverified) {
            manualActions.add(new ManualReviewItem(library,
                    "Depo durumu doğrulanamadı; koordinatları ve depo erişimini kontrol edin."));
        }
        if (!build.successful() && build.compilationErrors().isEmpty()) {
            manualActions.add(new ManualReviewItem("Maven derlemesi",
                    "Derleme " + build.status() + " durumuyla bitti; Maven çıktısını inceleyin."));
        }
        for (String className : classesWithoutSource) {
            manualActions.add(new ManualReviewItem(className,
                    "Kaynak dosya üretilemedi; decompile hatalarını kontrol edin."));
        }

        int totalClasses = analysis.jarContents().classFiles().size();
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
                        notFound.size() + unverified.size()));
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
}
