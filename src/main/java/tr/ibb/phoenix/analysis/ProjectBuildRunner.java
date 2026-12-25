package tr.ibb.phoenix.analysis;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Consumer;

/** Runs the initial build for a generated project. */
@FunctionalInterface
public interface ProjectBuildRunner {
    /** Runs Maven clean compile in the supplied project directory. */
    MavenBuildResult cleanCompile(Path projectDirectory) throws IOException;

    /**
     * Runs Maven clean compile and passes each console line to {@code outputLines} while the build
     * runs. Runners that cannot stream their output only report the result at the end.
     */
    default MavenBuildResult cleanCompile(Path projectDirectory, Consumer<String> outputLines) throws IOException {
        return cleanCompile(projectDirectory);
    }

    /**
     * Same as {@link #cleanCompile(Path, Consumer)} for a project that asks for Java
     * {@code javaRelease}; runners that can choose a JDK use the matching one.
     */
    default MavenBuildResult cleanCompile(Path projectDirectory, int javaRelease, Consumer<String> outputLines)
            throws IOException {
        return cleanCompile(projectDirectory, outputLines);
    }
}
