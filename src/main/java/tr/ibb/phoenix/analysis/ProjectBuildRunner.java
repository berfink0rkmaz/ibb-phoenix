package tr.ibb.phoenix.analysis;

import java.io.IOException;
import java.nio.file.Path;

/** Runs the initial build for a generated project. */
@FunctionalInterface
public interface ProjectBuildRunner {
    /** Runs Maven clean compile in the supplied project directory. */
    MavenBuildResult cleanCompile(Path projectDirectory) throws IOException;
}
