package tr.ibb.phoenix.decompile;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecompilationFailureMarkerTest {
    @Test
    void detectsFailureMarkerRegardlessOfCase() {
        assertTrue(DecompilationFailureMarker.present("// Failed to decompile this method"));
        assertFalse(DecompilationFailureMarker.present("failed to decompile"), "outside a comment it is plain text");
        assertFalse(DecompilationFailureMarker.present("valid Java source"));
        assertFalse(DecompilationFailureMarker.present(null));
    }

    @Test
    void detectsVineflowerFailureMarkers() {
        // The two forms Vineflower 1.12 writes: for a method and for a whole class.
        assertTrue(DecompilationFailureMarker.present("    // $VF: Couldn't be decompiled\n    throw null;"));
        assertTrue(DecompilationFailureMarker.present("/* $VF: Couldn't be decompiled. Class version not supported */"));
    }

    @Test
    void detectsCfrBlockCommentOverSeveralLines() {
        String cfr = """
                public void foo() {
                    /*
                     * This method has failed to decompile.  When submitting a bug report, please provide this stack trace
                     */
                    throw new IllegalStateException("Decompilation failed");
                }
                """;
        assertTrue(DecompilationFailureMarker.present(cfr));
    }

    @Test
    void ignoresTheWordsInsideStringsAndCharacters() {
        // The tool's own class keeps the markers in a list; decompiled, it must not count as a failure.
        assertFalse(DecompilationFailureMarker.present(
                "private static final List<String> FAILURE_MARKERS = List.of(\"failed to decompile\", \"couldn't be decompiled\");"));
        assertFalse(DecompilationFailureMarker.present("String s = \"a \\\" // failed to decompile\"; char q = '\\'';"));
        assertTrue(DecompilationFailureMarker.present("String s = \"/* not a comment\"; // $VF: Couldn't be decompiled"));
    }
}
