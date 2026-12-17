package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Executes Maven clean compile for a generated project with a fixed timeout. */
@Component
public class MavenProjectCompiler implements ProjectBuildRunner {
    private final String mavenExecutable;
    private final long timeoutSeconds;

    public MavenProjectCompiler(
            @Value("${phoenix.maven.executable:}") String mavenExecutable,
            @Value("${phoenix.project-build.timeout-seconds:180}") long timeoutSeconds) {
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("Build timeout must be greater than zero");
        }
        this.mavenExecutable = mavenExecutable == null || mavenExecutable.isBlank()
                ? defaultMavenExecutable() : mavenExecutable;
        this.timeoutSeconds = timeoutSeconds;
    }

    /** Captures Maven output and terminates the build and its child processes on timeout. */
    @Override
    public MavenBuildResult cleanCompile(Path projectDirectory) throws IOException {
        Path projectRoot = projectDirectory.toAbsolutePath().normalize();
        if (!Files.isRegularFile(projectRoot.resolve("pom.xml"))) {
            throw new IOException("Generated project has no pom.xml: " + projectRoot);
        }
        Path logFile = Files.createTempFile("phoenix-maven-build-", ".log");
        long startedAt = System.nanoTime();
        try {
            Process process;
            try {
                process = new ProcessBuilder(command(mavenExecutable, "-B", "clean", "compile"))
                        .directory(projectRoot.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(logFile.toFile())
                        .start();
            } catch (IOException startFailure) {
                return new MavenBuildResult(MavenBuildStatus.START_FAILED, null,
                        elapsedMillis(startedAt), startFailure.toString());
            }

            boolean finished;
            try {
                finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                terminate(process);
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for Maven build", interrupted);
            }
            String output = Files.readString(logFile);
            if (!finished) {
                terminate(process);
                return buildResult(MavenBuildStatus.TIMED_OUT, null, startedAt, output, projectRoot);
            }
            int exitCode = process.exitValue();
            return buildResult(exitCode == 0 ? MavenBuildStatus.SUCCESS : MavenBuildStatus.FAILED,
                    exitCode, startedAt, output, projectRoot);
        } finally {
            Files.deleteIfExists(logFile);
        }
    }

    /** Selects the Maven launcher and shell wrapper required by the current operating system. */
    static String defaultMavenExecutable() {
        return isWindows() ? "mvn.cmd" : "mvn";
    }

    /** Windows batch launchers must run through cmd.exe; Unix launchers can run directly. */
    static List<String> command(String executable, String... arguments) {
        List<String> command = new ArrayList<>();
        if (isWindows()) {
            command.add("cmd.exe");
            command.add("/c");
        }
        command.add(executable);
        command.addAll(List.of(arguments));
        return command;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
    }

    private static MavenBuildResult buildResult(
            MavenBuildStatus status, Integer exitCode, long startedAt, String output, Path projectRoot) {
        return new MavenBuildResult(status, exitCode, elapsedMillis(startedAt), output,
                MavenCompilationErrorParser.parse(output, projectRoot));
    }

    private static void terminate(Process process) {
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (RuntimeException unavailableProcessDetails) {
            // Some sandboxes deny process-table inspection; still stop Maven itself.
        }
        process.destroyForcibly();
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
