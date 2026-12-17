package tr.ibb.phoenix.analysis;

import tr.ibb.phoenix.decompile.DecompilationResult;

import java.nio.file.Path;
import java.util.List;

/** Summarizes the generated project files and the decompilation outcome. */
public record RecoveredProjectResult(
        Path projectDirectory,
        JarAnalysisReport analysisReport,
        DecompilationResult decompilation,
        List<String> copiedResources,
        ProjectDescriptor descriptor,
        MavenBuildResult buildResult,
        ProjectSummaryReport summaryReport) {
    public RecoveredProjectResult {
        copiedResources = List.copyOf(copiedResources);
    }
}
