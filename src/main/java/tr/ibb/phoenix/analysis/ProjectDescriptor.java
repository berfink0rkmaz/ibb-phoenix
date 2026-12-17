package tr.ibb.phoenix.analysis;

import java.nio.file.Path;
import java.util.List;

/** Summarizes the Maven descriptor and fallback libraries written for a recovered JAR. */
public record ProjectDescriptor(
        Path pomFile,
        int javaRelease,
        List<String> declaredDependencies,
        List<String> copiedLibraries) {
    public ProjectDescriptor {
        declaredDependencies = List.copyOf(declaredDependencies);
        copiedLibraries = List.copyOf(copiedLibraries);
    }
}
