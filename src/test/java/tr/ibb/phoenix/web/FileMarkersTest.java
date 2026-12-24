package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.analysis.MavenCompilationError;
import tr.ibb.phoenix.decompile.DecompilationError;
import tr.ibb.phoenix.decompile.DecompilationErrorType;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FileMarkersTest {
    @Test
    void countsCompilerErrorsPerFile() {
        FileMarkers markers = FileMarkers.of(List.of(
                new MavenCompilationError("src/main/java/a/A.java", 3, 5, "cannot find symbol"),
                new MavenCompilationError("src/main/java/a/A.java", 9, null, "incompatible types"),
                new MavenCompilationError("src/main/java/a/B.java", 1, 1, "x")), List.of());

        assertEquals(Map.of("src/main/java/a/A.java", 2, "src/main/java/a/B.java", 1), markers.errors());
        assertEquals(0, markers.errorsOf("src/main/java/a/C.java"));
    }

    @Test
    void mapsDecompiledClassesToTheirSourceFile() {
        FileMarkers markers = FileMarkers.of(List.of(), List.of(
                new DecompilationError("com/acme/Foo$Bar.class", DecompilationErrorType.CLASS_DECOMPILATION, "x"),
                new DecompilationError("BOOT-INF/classes/com/acme/Foo.class", DecompilationErrorType.CLASS_DECOMPILATION, "y"),
                new DecompilationError("", DecompilationErrorType.ENGINE, "engine crashed")));

        assertEquals(Map.of("src/main/java/com/acme/Foo.java", 2), markers.warnings());
    }

    @Test
    void ignoresEntriesThatAreNotClasses() {
        assertNull(FileMarkers.sourceFileOf("app.jar"));
        assertNull(FileMarkers.sourceFileOf(null));
        assertEquals("src/main/java/Top.java", FileMarkers.sourceFileOf("Top.class"));
    }
}
