package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs {@code mvn dependency:list} in the generated project. The project's .mvn/maven.config
 * points Maven to the project's settings.xml, so everything is resolved from Artifactory only.
 */
@Component
public class MavenDependencyLister implements DependencyLister {
    /** A fixed plugin version, so the result does not depend on the Maven installation. */
    static final String DEPENDENCY_PLUGIN = "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:list";

    private final String mavenExecutable;
    private final long timeoutSeconds;
    private final JdkLocator jdkLocator;

    /** Without a JDK folder: Maven always gets the JDK the tool runs on. */
    public MavenDependencyLister(String mavenExecutable, long timeoutSeconds) {
        this(mavenExecutable, timeoutSeconds, JdkLocator.toolJdkOnly());
    }

    @Autowired
    public MavenDependencyLister(
            @Value("${phoenix.maven.executable:}") String mavenExecutable,
            @Value("${phoenix.project-build.timeout-seconds:180}") long timeoutSeconds,
            JdkLocator jdkLocator) {
        this.jdkLocator = jdkLocator;
        if (timeoutSeconds <= 0) {
            throw new IllegalArgumentException("Build timeout must be greater than zero");
        }
        this.mavenExecutable = mavenExecutable == null || mavenExecutable.isBlank()
                ? MavenProjectCompiler.defaultMavenExecutable() : mavenExecutable;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public Result list(Path projectDirectory) throws IOException {
        return list(projectDirectory, Runtime.version().feature());
    }

    /** Runs with the same JDK the compile step will use, so both see the project the same way. */
    @Override
    public Result list(Path projectDirectory, int javaRelease) throws IOException {
        Path projectRoot = projectDirectory.toAbsolutePath().normalize();
        if (!Files.isRegularFile(projectRoot.resolve("pom.xml"))) {
            throw new IOException("Project has no pom.xml: " + projectRoot);
        }
        Path outputFile = Files.createTempFile("phoenix-dependency-list-", ".txt");
        Path logFile = Files.createTempFile("phoenix-dependency-list-", ".log");
        try {
            Process process;
            try {
                ProcessBuilder builder = new ProcessBuilder(MavenProjectCompiler.command(mavenExecutable, "-B",
                        DEPENDENCY_PLUGIN, "-DoutputFile=" + outputFile, "-DappendOutput=false"))
                        .directory(projectRoot.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(logFile.toFile());
                jdkLocator.select(javaRelease, projectRoot).applyTo(builder.environment());
                process = builder.start();
            } catch (IOException startFailure) {
                return Result.failed("Maven başlatılamadı: " + startFailure.getMessage());
            }
            boolean finished;
            try {
                finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                process.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while listing dependencies", interrupted);
            }
            if (!finished) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                return Result.failed("mvn dependency:list " + timeoutSeconds + " saniyede bitmedi");
            }
            if (process.exitValue() != 0) {
                return Result.failed(firstError(Files.readString(logFile)));
            }
            return new Result(true, parse(Files.readString(outputFile)), null);
        } finally {
            Files.deleteIfExists(outputFile);
            Files.deleteIfExists(logFile);
        }
    }

    /**
     * Reads lines such as {@code org.springframework:spring-web:jar:5.3.31:compile} or, with a
     * classifier, {@code group:artifact:jar:linux-x86_64:1.0:runtime}. Newer plugin versions may
     * add {@code -- module name} after the coordinate; only the first word is read.
     */
    static List<ResolvedDependency> parse(String output) {
        List<ResolvedDependency> dependencies = new ArrayList<>();
        for (String rawLine : output.split("\\R")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            String coordinate = line.split("\\s+")[0];
            String[] parts = coordinate.split(":");
            if (parts.length == 5) {
                dependencies.add(new ResolvedDependency(parts[0], parts[1], parts[2], null, parts[3], parts[4]));
            } else if (parts.length == 6) {
                dependencies.add(new ResolvedDependency(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5]));
            }
        }
        return List.copyOf(dependencies);
    }

    /**
     * The first [ERROR] line, and the first "Caused by" line when there is one, which usually
     * names the real reason (for example a 401 from the repository for one artifact).
     */
    static String firstError(String log) {
        String error = null;
        String cause = null;
        for (String line : log.split("\\R")) {
            String trimmed = line.trim();
            boolean fatal = trimmed.startsWith("[FATAL]");
            if (!fatal && !trimmed.startsWith("[ERROR]")) {
                continue;
            }
            // Maven sometimes repeats the level: "[ERROR] [ERROR] Some problems were encountered...".
            String message = trimmed;
            while (message.startsWith("[ERROR]") || message.startsWith("[FATAL]")) {
                message = message.substring("[ERROR]".length()).trim();
            }
            if (message.isEmpty()) {
                continue;
            }
            if (cause == null && (fatal || message.startsWith("Caused by:"))) {
                cause = message.startsWith("Caused by:") ? message.substring("Caused by:".length()).trim() : message;
            } else if (error == null) {
                error = message;
            }
        }
        if (error == null) {
            return cause == null ? "mvn dependency:list başarısız oldu" : shorten(cause);
        }
        return cause == null ? shorten(error) : shorten(error) + " Nedeni: " + shorten(cause);
    }

    private static String shorten(String message) {
        return message.length() > 400 ? message.substring(0, 400) + "…" : message;
    }
}
