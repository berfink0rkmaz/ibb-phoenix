package tr.ibb.phoenix.decompile;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecompilationFailureMarkerTest {
    @Test
    void detectsFailureMarkerRegardlessOfCase() {
        assertTrue(DecompilationFailureMarker.present("// Failed to decompile this method"));
        assertTrue(DecompilationFailureMarker.present("failed to decompile"));
        assertFalse(DecompilationFailureMarker.present("valid Java source"));
        assertFalse(DecompilationFailureMarker.present(null));
    }
}
