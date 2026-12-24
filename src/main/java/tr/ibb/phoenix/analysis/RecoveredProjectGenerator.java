package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.JarResourceExtractor;
import tr.ibb.phoenix.decompile.DecompilationResult;
import tr.ibb.phoenix.decompile.DecompilationWorkspace;
import tr.ibb.phoenix.decompile.Decompiler;
import tr.ibb.phoenix.decompile.DecompilerSelector;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Builds the IntelliJ-friendly Maven project structure around a source JAR. */
@Component
public class RecoveredProjectGenerator {
    private final JarAnalysisService analysisService;
    private final DecompilerSelector decompilerSelector;
    private final JarResourceExtractor resourceExtractor;
    private final MavenProjectDescriptorGenerator descriptorGenerator;
    private final MavenSettingsWriter settingsWriter;
    private final ProjectBuildRunner buildRunner;
    private final ProjectSummaryReportGenerator summaryReportGenerator;

    public RecoveredProjectGenerator(
            JarAnalysisService analysisService,
            DecompilerSelector decompilerSelector,
            JarResourceExtractor resourceExtractor,
            MavenProjectDescriptorGenerator descriptorGenerator,
            MavenSettingsWriter settingsWriter,
            ProjectBuildRunner buildRunner,
            ProjectSummaryReportGenerator summaryReportGenerator) {
        this.analysisService = analysisService;
        this.decompilerSelector = decompilerSelector;
        this.resourceExtractor = resourceExtractor;
        this.descriptorGenerator = descriptorGenerator;
        this.settingsWriter = settingsWriter;
        this.buildRunner = buildRunner;
        this.summaryReportGenerator = summaryReportGenerator;
    }

    /** Analyzes, decompiles and assembles the JAR into a new Maven project folder. */
    public RecoveredProjectResult generate(Path inputJar, Path outputDirectory) throws IOException {
        return generate(inputJar, outputDirectory, decompilerSelector.getSelectedDecompiler(), RecoveryListener.NONE);
    }

    /**
     * Same as {@link #generate(Path, Path)}, but with the engine chosen by the caller and with
     * progress reported to {@code listener} (stages ANALYSIS to REPORT and Maven's output lines).
     */
    public RecoveredProjectResult generate(
            Path inputJar, Path outputDirectory, Decompiler decompiler, RecoveryListener listener) throws IOException {
        if (inputJar == null || !Files.isRegularFile(inputJar)) {
            throw new IOException("JAR file does not exist: " + inputJar);
        }
        if (outputDirectory == null) {
            throw new IllegalArgumentException("Output directory must not be null");
        }
        Objects.requireNonNull(decompiler, "decompiler must not be null");
        Objects.requireNonNull(listener, "listener must not be null");

        Path projectRoot = outputDirectory.toAbsolutePath().normalize();
        prepareOutputDirectory(projectRoot);
        Files.createDirectories(projectRoot.resolve("src/main/java"));
        Files.createDirectories(projectRoot.resolve("src/main/resources"));
        Files.createDirectories(projectRoot.resolve("lib"));

        listener.stageStarted(RecoveryStage.ANALYSIS);
        JarAnalysisReport report = analysisService.analyze(inputJar);
        listener.stageFinished(RecoveryStage.ANALYSIS, report.classes().size() + " sınıf okundu, "
                + report.libraryCatalog().size() + " kütüphane bulundu");

        listener.stageStarted(RecoveryStage.DECOMPILE);
        // The decompiler sees only the application classes; the JAR's libraries are passed as
        // references. The workspace's temporary files are deleted when the block ends.
        DecompilationResult decompilation;
        try (DecompilationWorkspace workspace = DecompilationWorkspace.prepare(inputJar)) {
            decompilation = decompiler.decompile(workspace.input(), projectRoot);
        }
        listener.stageFinished(RecoveryStage.DECOMPILE, decompilation.decompilerName() + ": "
                + decompilation.generatedFiles().size() + " dosya, "
                + decompilation.errors().size() + " hata");

        listener.stageStarted(RecoveryStage.PROJECT);
        report = report.withDecompilationErrors(decompilation.errors());
        List<String> copiedResources = resourceExtractor.copyResources(inputJar, projectRoot);
        ProjectDescriptor descriptor = descriptorGenerator.generate(inputJar, report, projectRoot);
        Files.writeString(projectRoot.resolve("analysis-report.json"), analysisService.toJson(report));
        writeProjectFiles(projectRoot, inputJar, decompilation);
        settingsWriter.write(projectRoot);
        listener.stageFinished(RecoveryStage.PROJECT, "pom.xml, settings.xml ve "
                + copiedResources.size() + " kaynak dosya yazıldı");

        listener.stageStarted(RecoveryStage.BUILD);
        listener.log("$ mvn -B clean compile");
        MavenBuildResult buildResult = buildRunner.cleanCompile(projectRoot, listener::log);
        String buildDetail = "Maven: " + buildResult.status() + " (" + buildResult.elapsedMillis() / 1000 + " sn)";
        if (buildResult.successful()) {
            listener.stageFinished(RecoveryStage.BUILD, buildDetail);
        } else {
            listener.stageFailed(RecoveryStage.BUILD, buildDetail);
        }

        listener.stageStarted(RecoveryStage.REPORT);
        ProjectSummaryReport summaryReport = summaryReportGenerator.generate(
                projectRoot, report, decompilation, buildResult);
        summaryReportGenerator.write(projectRoot, summaryReport);
        listener.stageFinished(RecoveryStage.REPORT, summaryReport.compiledClasses() + "/"
                + summaryReport.totalClasses() + " sınıf derlendi");

        return new RecoveredProjectResult(
                projectRoot, report, decompilation, copiedResources, descriptor, buildResult, summaryReport);
    }

    private static void prepareOutputDirectory(Path projectRoot) throws IOException {
        if (Files.exists(projectRoot) && !Files.isDirectory(projectRoot)) {
            throw new IOException("Output path is not a directory: " + projectRoot);
        }
        if (Files.isDirectory(projectRoot)) {
            try (var entries = Files.list(projectRoot)) {
                if (entries.findAny().isPresent()) {
                    throw new IOException("Output directory is not empty: " + projectRoot);
                }
            }
        }
        Files.createDirectories(projectRoot);
    }

    private static void writeProjectFiles(
            Path projectRoot, Path inputJar, DecompilationResult decompilation) throws IOException {
        Files.writeString(projectRoot.resolve(".gitignore"), """
                /target/
                .idea/
                *.iml
                .DS_Store
                *.log
                """);

        String jarName = inputJar.getFileName().toString();
        String projectReadme = """
                # Recovered project: %s

                This Maven project was generated from `%s`. Decompiled sources may need manual review.

                ## Build

                Maven uses the project-local `settings.xml` through `.mvn/maven.config`.

                ```bash
                mvn clean verify
                ```

                See `analysis-report.json` for detected libraries and decompilation errors.
                See `summary-report.md` or `summary-report.json` for compilation counts,
                missing libraries and items that still need manual review.

                In IntelliJ IDEA, open this folder or its `pom.xml` as a Maven project.
                If the IDE does not read `.mvn/maven.config`, set `settings.xml` as the
                Maven user settings file in the IDE's Maven settings.

                Decompilation status: `%s`.
                """.formatted(stripJarExtension(jarName), jarName, decompilation.status());
        Files.writeString(projectRoot.resolve("README.md"), projectReadme);
    }

    private static String stripJarExtension(String name) {
        return name.endsWith(".jar") ? name.substring(0, name.length() - 4) : name;
    }
}
