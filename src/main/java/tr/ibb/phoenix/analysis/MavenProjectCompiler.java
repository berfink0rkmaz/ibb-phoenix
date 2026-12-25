package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Executes Maven clean compile for a generated project with a fixed timeout. */
@Component
public class MavenProjectCompiler implements ProjectBuildRunner {
    static final long OUTPUT_POLL_MILLIS = 200;

    private final String mavenExecutable;
    private final long timeoutSeconds;
    private final JdkLocator jdkLocator;

    /** Without a JDK folder: Maven always gets the JDK the tool runs on. */
    public MavenProjectCompiler(String mavenExecutable, long timeoutSeconds) {
        this(mavenExecutable, timeoutSeconds, JdkLocator.toolJdkOnly());
    }

    @Autowired
    public MavenProjectCompiler(
            @Value("${phoenix.maven.executable:}") String mavenExecutable,
            @Value("${phoenix.project-build.timeout-seconds:180}") long timeoutSeconds,
            JdkLocator jdkLocator) {
        this.jdkLocator = jdkLocator;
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
        return cleanCompile(projectDirectory, line -> { });
    }

    /**
     * Same as {@link #cleanCompile(Path)}, and passes every output line to {@code outputLines}
     * while Maven is still running. Maven writes to a log file; the file is read again every
     * {@value #OUTPUT_POLL_MILLIS} ms for new lines.
     */
    @Override
    public MavenBuildResult cleanCompile(Path projectDirectory, Consumer<String> outputLines) throws IOException {
        return cleanCompile(projectDirectory, Runtime.version().feature(), outputLines);
    }

    /**
     * Runs the build with JAVA_HOME set to the JDK that matches {@code javaRelease}, the Java level
     * of the project's pom.xml (see {@link JdkLocator}). Maven itself would use the user's JAVA_HOME.
     */
    @Override
    public MavenBuildResult cleanCompile(Path projectDirectory, int javaRelease, Consumer<String> outputLines)
            throws IOException {
        Path projectRoot = projectDirectory.toAbsolutePath().normalize();
        BuildJdk buildJdk = jdkLocator.select(javaRelease, projectRoot);
        if (!Files.isRegularFile(projectRoot.resolve("pom.xml"))) {
            throw new IOException("Generated project has no pom.xml: " + projectRoot);
        }
        Path logFile = Files.createTempFile("phoenix-maven-build-", ".log");
        long startedAt = System.nanoTime();
        try {
            Process process;
            try {
                ProcessBuilder builder = new ProcessBuilder(command(mavenExecutable, "-B", "clean", "compile"))
                        .directory(projectRoot.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(logFile.toFile());
                buildJdk.applyTo(builder.environment());
                outputLines.accept(buildJdk.consoleLine());
                process = builder.start();
            } catch (IOException startFailure) {
                return new MavenBuildResult(MavenBuildStatus.START_FAILED, null,
                        elapsedMillis(startedAt), buildJdk.consoleLine() + "\n" + startFailure,
                        List.of(), buildJdk.description());
            }

            LogFileFollower follower = new LogFileFollower(logFile, outputLines);
            long deadline = startedAt + TimeUnit.SECONDS.toNanos(timeoutSeconds);
            boolean finished = false;
            try {
                while (!finished) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) {
                        break;
                    }
                    finished = process.waitFor(
                            Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(OUTPUT_POLL_MILLIS)),
                            TimeUnit.NANOSECONDS);
                    follower.readNewLines();
                }
            } catch (InterruptedException interrupted) {
                terminate(process);
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for Maven build", interrupted);
            }
            if (!finished) {
                terminate(process);
            }
            follower.finish();
            String output = buildJdk.consoleLine() + "\n" + Files.readString(logFile);
            if (!finished) {
                return buildResult(MavenBuildStatus.TIMED_OUT, null, startedAt, output, projectRoot, buildJdk);
            }
            int exitCode = process.exitValue();
            return buildResult(exitCode == 0 ? MavenBuildStatus.SUCCESS : MavenBuildStatus.FAILED,
                    exitCode, startedAt, output, projectRoot, buildJdk);
        } finally {
            Files.deleteIfExists(logFile);
        }
    }

    /** Reads the lines Maven has added to its log file since the last call. */
    private static final class LogFileFollower {
        private final Path logFile;
        private final Consumer<String> outputLines;
        private final ByteArrayOutputStream partialLine = new ByteArrayOutputStream();
        private long position;

        LogFileFollower(Path logFile, Consumer<String> outputLines) {
            this.logFile = logFile;
            this.outputLines = outputLines;
        }

        void readNewLines() throws IOException {
            try (SeekableByteChannel channel = Files.newByteChannel(logFile, StandardOpenOption.READ)) {
                if (channel.size() <= position) {
                    return;
                }
                channel.position(position);
                ByteBuffer buffer = ByteBuffer.allocate(8192);
                int read;
                while ((read = channel.read(buffer)) > 0) {
                    position += read;
                    buffer.flip();
                    while (buffer.hasRemaining()) {
                        byte next = buffer.get();
                        if (next == '\n') {
                            emit();
                        } else {
                            partialLine.write(next);
                        }
                    }
                    buffer.clear();
                }
            }
        }

        /** Reads what is left and passes on a last line that has no line break. */
        void finish() throws IOException {
            readNewLines();
            if (partialLine.size() > 0) {
                emit();
            }
        }

        private void emit() {
            String line = partialLine.toString(StandardCharsets.UTF_8);
            partialLine.reset();
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            outputLines.accept(line);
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

    private static MavenBuildResult buildResult(MavenBuildStatus status, Integer exitCode, long startedAt,
            String output, Path projectRoot, BuildJdk buildJdk) {
        return new MavenBuildResult(status, exitCode, elapsedMillis(startedAt), output,
                MavenCompilationErrorParser.parse(output, projectRoot), buildJdk.description());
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
