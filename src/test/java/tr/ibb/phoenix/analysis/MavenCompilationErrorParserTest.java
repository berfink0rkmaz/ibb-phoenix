package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MavenCompilationErrorParserTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Creating symbolic links needs extra rights on Windows")
    void shortensPathsWhenTheProjectIsReachedThroughASymbolicLink() throws Exception {
        // Like /tmp -> /private/tmp on macOS: the project is given through a link, Maven prints the real path.
        Path realProject = Files.createDirectories(temporaryDirectory.resolve("real/project"));
        Path source = Files.createDirectories(realProject.resolve("src/main/java/demo")).resolve("A.java");
        Files.writeString(source, "class A {}");
        Path linkedProject = Files.createSymbolicLink(temporaryDirectory.resolve("link"), realProject);
        String output = "[ERROR] " + source.toRealPath() + ":[3,5] cannot find symbol\n"
                + "[ERROR] " + source.toRealPath().resolveSibling("Missing.java") + ":[1,1] error\n";

        List<MavenCompilationError> errors = MavenCompilationErrorParser.parse(output, linkedProject);

        assertEquals("src/main/java/demo/A.java", errors.get(0).file());
        assertEquals("src/main/java/demo/Missing.java", errors.get(1).file(),
                "a file that no longer exists is still placed inside the project");
    }

    @Test
    void mergesTheTwoCopiesMavenPrintsOfEachError() throws Exception {
        Path project = Files.createDirectories(temporaryDirectory.resolve("project"));
        String archive = project.resolve("src/main/java/demo/Archive.java").toString();
        String loader = project.resolve("src/main/java/demo/Loader.java").toString();
        String output = String.join("\n",
                "[ERROR] COMPILATION ERROR : ",
                "[ERROR] " + archive + ":[18,18] cannot find symbol",
                "  symbol:   class Entry",
                "[ERROR] " + loader + ":[167,29] reference to doPrivileged is ambiguous",
                "[INFO] 2 errors ",
                "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.14.1:compile",
                "[ERROR] " + archive + ":[18,18] cannot find symbol",
                "[ERROR]   symbol: class Entry",
                "[ERROR] " + loader + ":[167,29] reference to doPrivileged is ambiguous",
                "[ERROR]   both method doPrivileged(PrivilegedAction) and doPrivileged(PrivilegedExceptionAction) match",
                "[ERROR] -> [Help 1]",
                "[ERROR] ",
                "[ERROR] Re-run Maven using the -X switch to enable full debug logging.");

        List<MavenCompilationError> errors = MavenCompilationErrorParser.parse(output, project);

        assertEquals(2, errors.size());
        assertEquals("src/main/java/demo/Archive.java", errors.get(0).file());
        assertEquals(18, errors.get(0).line());
        assertEquals("cannot find symbol; symbol: class Entry", errors.get(0).message());
        assertEquals("reference to doPrivileged is ambiguous; both method doPrivileged(PrivilegedAction)"
                + " and doPrivileged(PrivilegedExceptionAction) match", errors.get(1).message(),
                "later Maven lines such as '-> [Help 1]' must not be attached to the last error");
    }

    @Test
    void keepsDifferentErrorsAtTheSameLocationSeparate() throws Exception {
        Path project = Files.createDirectories(temporaryDirectory.resolve("project"));
        String file = project.resolve("src/main/java/demo/A.java").toString();
        String output = "[ERROR] " + file + ":[4,7] cannot find symbol\n"
                + "[ERROR] " + file + ":[4,7] incompatible types: int cannot be converted to String\n";

        List<MavenCompilationError> errors = MavenCompilationErrorParser.parse(output, project);

        assertEquals(2, errors.size());
    }

    @Test
    void removesTheSlashThatMavenWritesBeforeAWindowsDrive() {
        assertEquals("C:/Users/a/proje/src/main/java/demo/A.java",
                MavenCompilationErrorParser.withoutSlashBeforeDrive("/C:/Users/a/proje/src/main/java/demo/A.java", true));
        assertEquals("D:\\proje\\A.java",
                MavenCompilationErrorParser.withoutSlashBeforeDrive("/D:\\proje\\A.java", true));
        // On macOS/Linux "/C:/..." is a valid absolute path and is left alone.
        assertEquals("/C:/x/A.java", MavenCompilationErrorParser.withoutSlashBeforeDrive("/C:/x/A.java", false));
        assertEquals("/Users/a/A.java", MavenCompilationErrorParser.withoutSlashBeforeDrive("/Users/a/A.java", true));
    }

    @Test
    void keepsAPathTheSystemCannotReadAsTextInsteadOfFailing() {
        // A NUL character is invalid on every OS, like "C:" is invalid after a leading '/' on Windows.
        String output = "[ERROR] /bad\u0000dir/A.java:[3,5] cannot find symbol";

        List<MavenCompilationError> errors = MavenCompilationErrorParser.parse(output, temporaryDirectory);

        assertEquals(List.of(new MavenCompilationError("/bad\u0000dir/A.java", 3, 5, "cannot find symbol")), errors);
    }
}
