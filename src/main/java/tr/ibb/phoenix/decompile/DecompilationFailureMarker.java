package tr.ibb.phoenix.decompile;

import java.util.Locale;

/** Detects error text that a decompiler may write inside generated Java source. */
final class DecompilationFailureMarker {
    private static final String FAILURE_MARKER = "failed to decompile";

    private DecompilationFailureMarker() {
    }

    static boolean present(String source) {
        return source != null && source.toLowerCase(Locale.ROOT).contains(FAILURE_MARKER);
    }
}
