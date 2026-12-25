package tr.ibb.phoenix.analysis;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Asks Maven which artifacts a project's pom.xml brings in, direct and transitive. Used when the
 * JAR carries its original pom.xml, to see which of its BOOT-INF/lib JARs that pom already covers.
 */
@FunctionalInterface
public interface DependencyLister {
    /** Resolves the project's dependencies with the project's own settings.xml. */
    Result list(Path projectDirectory) throws IOException;

    /** Same as {@link #list(Path)} with the JDK for Java {@code javaRelease}, where the lister can choose one. */
    default Result list(Path projectDirectory, int javaRelease) throws IOException {
        return list(projectDirectory);
    }

    /** One resolved artifact, as {@code mvn dependency:list} prints it. */
    record ResolvedDependency(
            String groupId, String artifactId, String type, String classifier, String version, String scope) {

        /** The file name Maven and Spring Boot give the artifact, e.g. spring-web-5.3.31.jar. */
        public String fileName() {
            return artifactId + "-" + version + (classifier == null ? "" : "-" + classifier) + "." + type;
        }

        public String groupArtifact() {
            return groupId + ":" + artifactId;
        }
    }

    /** {@code failure} is a short reason when Maven could not resolve the pom; dependencies are then empty. */
    record Result(boolean successful, List<ResolvedDependency> dependencies, String failure) {
        public Result {
            dependencies = List.copyOf(dependencies);
        }

        static Result failed(String reason) {
            return new Result(false, List.of(), reason);
        }
    }
}
