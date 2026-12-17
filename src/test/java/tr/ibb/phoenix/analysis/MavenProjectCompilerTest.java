package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;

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
    void stopsMavenAfterConfiguredTimeout() throws Exception {
        Path project = projectDirectory();
        MavenProjectCompiler compiler = compilerWithCommand("exec sleep 5", 1);

        MavenBuildResult result = compiler.cleanCompile(project);

        assertEquals(MavenBuildStatus.TIMED_OUT, result.status());
        assertTrue(result.elapsedMillis() < 4000);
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
