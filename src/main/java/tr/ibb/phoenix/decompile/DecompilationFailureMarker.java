package tr.ibb.phoenix.decompile;

import java.util.List;
import java.util.Locale;

/** Detects error text that a decompiler may write inside generated Java source. */
final class DecompilationFailureMarker {
    /**
     * CFR writes "This method has failed to decompile."; Vineflower writes
     * "$VF: Couldn't be decompiled" for a method or a whole class (text checked in Vineflower 1.12).
     */
    private static final List<String> FAILURE_MARKERS = List.of("failed to decompile", "couldn't be decompiled");

    private DecompilationFailureMarker() {
    }

    static boolean present(String source) {
        if (source == null) {
            return false;
        }
        String lowerCase = source.toLowerCase(Locale.ROOT);
        return FAILURE_MARKERS.stream().anyMatch(lowerCase::contains);
    }
}
