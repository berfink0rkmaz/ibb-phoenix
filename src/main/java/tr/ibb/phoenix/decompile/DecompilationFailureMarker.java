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
        // Both engines write the note as a comment, so a "string" in the code that holds
        // the same words (like FAILURE_MARKERS above) is not a failure.
        String comments = commentsOf(source).toLowerCase(Locale.ROOT);
        return FAILURE_MARKERS.stream().anyMatch(comments::contains);
    }

    /**
     * Only the text inside // and block comments; code, "string" and 'c' values are skipped.
     * Java text blocks are not handled separately; a // inside one may be read as a comment.
     */
    static String commentsOf(String source) {
        StringBuilder comments = new StringBuilder();
        boolean inBlock = false;
        boolean inString = false;
        boolean inChar = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            char next = i + 1 < source.length() ? source.charAt(i + 1) : '\0';
            if (inBlock) {
                if (c == '*' && next == '/') {
                    inBlock = false;
                    i++;
                    comments.append('\n');
                } else {
                    comments.append(c);
                }
            } else if (inString || inChar) {
                if (c == '\\') {
                    i++; // skips \" and \'
                } else if (inString && c == '"') {
                    inString = false;
                } else if (inChar && c == '\'') {
                    inChar = false;
                }
            } else if (c == '/' && next == '/') {
                int end = source.indexOf('\n', i);
                end = end < 0 ? source.length() : end;
                comments.append(source, i, end).append('\n');
                i = end;
            } else if (c == '/' && next == '*') {
                inBlock = true;
                i++;
            } else if (c == '"') {
                inString = true;
            } else if (c == '\'') {
                inChar = true;
            }
        }
        return comments.toString();
    }
}
