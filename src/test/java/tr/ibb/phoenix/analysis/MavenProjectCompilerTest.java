package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisabledOnOs(value = OS.WINDOWS, disabledReason = "These unit tests use POSIX shell scripts as fake Maven launchers")
class MavenProjectCompilerTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void capturesSuccessfulMavenOutput() throws Exception {
        Path project = projectDirectory();
        MavenProjectCompiler compiler = compilerWithCommand("echo BUILD_SUCCESS; exit 0", 5);

        MavenBuildResult result = compiler.cleanCompile(project);

        assertEquals(MavenBuildStatus.SUCCESS, result.status());
        assertEquals(0, result.exitCode());
        assertTrue(result.output().contains("BUILD_SUCCESS"));
    }

    @Test
    void reportsNonzeroMavenExitCode() throws Exception {
        Path project = projectDirectory();
        MavenProjectCompiler compiler = compilerWithCommand("echo BUILD_FAILED; exit 7", 5);

        MavenBuildResult result = compiler.cleanCompile(project);

        assertEquals(MavenBuildStatus.FAILED, result.status());
        assertEquals(7, result.exitCode());
        assertTrue(result.output().contains("BUILD_FAILED"));
        assertFalse(result.successful());
    }

    @Test
    void reportsCompilerErrorsBySourceFileAndReason() throws Exception {
        Path project = projectDirectory();
        Path source = project.resolve("src/main/java/example/Hello.java");
        String diagnostic = "[ERROR] " + source + ":[7,12] cannot find symbol";
        MavenProjectCompiler compiler = compilerWithCommand(
                "echo '" + diagnostic + "'; "
                        + "echo '[ERROR]   symbol: method missing()'; "
                        + "echo '[ERROR]   location: class Hello'; exit 1",
                5);

        MavenBuildResult result = compiler.cleanCompile(project);

        assertEquals(MavenBuildStatus.FAILED, result.status());
        assertEquals(1, result.compilationErrors().size());
        MavenCompilationError error = result.compilationErrors().getFirst();
        assertEquals("src/main/java/example/Hello.java", error.file());
        assertEquals(7, error.line());
        assertEquals(12, error.column());
        assertEquals("cannot find symbol; symbol: method missing(); location: class Hello", error.message());
    }

    @Test
    void passesOutputLinesWhileMavenIsStillRunning() throws Exception {
        Path project = projectDirectory();
        Path marker = temporaryDirectory.resolve("first-line-seen");
        // The fake Maven prints a line, then waits until the test has seen that line.
        MavenProjectCompiler compiler = compilerWithCommand(
                "echo '[INFO] Scanning for projects...'; "
                        + "i=0; while [ ! -f '" + marker + "' ] && [ $i -lt 50 ]; do sleep 0.1; i=$((i+1)); done; "
                        + "printf 'last line without break'; exit 0",
                10);
        List<String> lines = new CopyOnWriteArrayList<>();

        MavenBuildResult result = compiler.cleanCompile(project, line -> {
            lines.add(line);
            if (line.startsWith("[INFO] Scanning")) {
                try {
                    Files.writeString(marker, "seen");
                } catch (java.io.IOException exception) {
                    throw new java.io.UncheckedIOException(exception);
                }
            }
        });

        assertEquals(MavenBuildStatus.SUCCESS, result.status());
        // The first line says which JDK Maven was given; then Maven's own lines follow.
        assertEquals(3, lines.size(), lines.toString());
        assertTrue(lines.get(0).startsWith("[phoenix] Derleme JDK'sı: "), lines.get(0));
        assertEquals(List.of("[INFO] Scanning for projects...", "last line without break"), lines.subList(1, 3));
        // The marker was written during the build, so the first line arrived before Maven ended.
        assertTrue(result.elapsedMillis() < 4000, "line was streamed before the 5 second fallback");
    }

    @Test
    void stopsMavenAfterConfiguredTimeout() throws Exception {
        Path project = projectDirectory();
        MavenProjectCompiler compiler = compilerWithCommand("exec sleep 5", 1);

        MavenBuildResult result = compiler.cleanCompile(project);

        assertEquals(MavenBuildStatus.TIMED_OUT, result.status());
        assertTrue(result.elapsedMillis() < 4000);
    }

    @Test
    @org.junit.jupiter.api.condition.DisabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void startsMavenWithTheJdkThatMatchesThePomsJavaLevel() throws Exception {
        Path project = projectDirectory();
        Path jdk17 = JdkLocatorTest.fakeJdk(temporaryDirectory.resolve("jdks/corretto-17"), "17.0.12");
        JdkLocatorTest.fakeJdk(temporaryDirectory.resolve("jdks/zulu-8.jdk/Contents/Home"), "1.8.0_504");
        Path executable = temporaryDirectory.resolve("fake-mvn");
        Files.writeString(executable, "#!/bin/sh\necho \"JAVA_HOME=$JAVA_HOME\"\n");
        Files.setPosixFilePermissions(executable, Set.of(PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        MavenProjectCompiler compiler = new MavenProjectCompiler(executable.toString(), 10,
                new JdkLocator(temporaryDirectory.resolve("jdks").toString()));

        MavenBuildResult result = compiler.cleanCompile(project, 17, line -> { });

        assertTrue(result.output().contains("JAVA_HOME=" + jdk17), result.output());
        assertTrue(result.buildJdk().startsWith("Java 17 (pom: Java 17, "), result.buildJdk());
    }

    private Path projectDirectory() throws Exception {
        Path project = Files.createDirectories(temporaryDirectory.resolve("project"));
        Files.writeString(project.resolve("pom.xml"), "<project/>");
        return project;
    }

    private MavenProjectCompiler compilerWithCommand(String command, long timeoutSeconds) throws Exception {
        Path executable = temporaryDirectory.resolve("fake-mvn");
        Files.writeString(executable, "#!/bin/sh\n" + command + "\n");
        Files.setPosixFilePermissions(executable, Set.of(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE));
        return new MavenProjectCompiler(executable.toString(), timeoutSeconds);
    }
}
