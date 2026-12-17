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
        List<String> compiledClassNames = new ArrayList<>();
        List<String> classesNotCompiled = new ArrayList<>();
        for (ClassFileInfo classInfo : analysis.classes()) {
            Path classFile = normalizedRoot.resolve("target/classes")
                    .resolve(classInfo.className().replace('.', '/') + ".class");
            if (Files.isRegularFile(classFile)) {
                compiledClassNames.add(classInfo.className());
            } else {
                classesNotCompiled.add(classInfo.className());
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
        for (String className : classesNotCompiled) {
            String sourceFile = "src/main/java/" + className.replace('.', '/') + ".java";
            boolean hasDiagnostic = build.compilationErrors().stream()
                    .anyMatch(error -> error.file().equals(sourceFile));
            if (!hasDiagnostic) {
                manualActions.add(new ManualReviewItem(className,
                        "Derlenmiş .class çıktısı yok; decompile sonucunu ve Maven tanılarını kontrol edin."));
            }
        }

        return new ProjectSummaryReport(
                analysis.jarContents().classFiles().size(),
                compiledClassNames.size(),
                compiledClassNames,
                classesNotCompiled,
                notFound,
                unverified,
                manualActions,
                build.status());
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
