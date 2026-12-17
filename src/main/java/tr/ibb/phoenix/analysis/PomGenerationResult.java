package tr.ibb.phoenix.analysis;

import java.nio.file.Path;
import java.util.List;

/** Reports the generated POM path, Java release and Maven dependencies. */
public record PomGenerationResult(Path pomFile, int javaRelease, List<String> declaredDependencies) {
    public PomGenerationResult {
        declaredDependencies = List.copyOf(declaredDependencies);
    }
}
