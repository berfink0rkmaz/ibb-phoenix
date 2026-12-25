package tr.ibb.phoenix.analysis;

import java.io.File;
import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extracts file and source location diagnostics from Maven compiler output. */
final class MavenCompilationErrorParser {
    private static final Pattern DIAGNOSTIC = Pattern.compile(
            "^\\[ERROR]\\s+(.+?\\.java):\\[(\\d+)(?:,(\\d+))?]\\s*(.*)$");
    private static final Pattern DETAIL = Pattern.compile("^\\[ERROR]\\s{2,}(.*)$");
    /** Maven on Windows writes "/C:/Users/..."; the leading '/' makes the path invalid there. */
    private static final Pattern SLASH_BEFORE_DRIVE = Pattern.compile("^/[A-Za-z]:[/\\\\].*");
    private static final boolean WINDOWS = File.separatorChar == '\\';

    private MavenCompilationErrorParser() { }

    /**
     * Maven prints every compiler error twice: once under "COMPILATION ERROR" and once in the
     * "Failed to execute goal" summary, where detail lines such as "symbol: class Entry" follow.
     * Errors are therefore merged by file, line, column and message, and detail lines are added
     * only to the error they directly follow.
     */
    static List<MavenCompilationError> parse(String output, Path projectRoot) {
        Path realRoot = realPath(projectRoot);
        List<MavenCompilationError> errors = new ArrayList<>();
        Map<String, Integer> indexByLocation = new HashMap<>();
        int current = -1;
        for (String line : output.split("\\R")) {
            Matcher diagnostic = DIAGNOSTIC.matcher(line);
            if (diagnostic.matches()) {
                String file = displayPath(diagnostic.group(1), realRoot);
                int lineNumber = Integer.parseInt(diagnostic.group(2));
                Integer column = diagnostic.group(3) == null ? null : Integer.parseInt(diagnostic.group(3));
                String message = diagnostic.group(4).trim();
                String key = file + ":" + lineNumber + ":" + column + ":" + message;
                Integer existing = indexByLocation.get(key);
                if (existing == null) {
                    errors.add(new MavenCompilationError(file, lineNumber, column, message));
                    current = errors.size() - 1;
                    indexByLocation.put(key, current);
                } else {
                    current = existing;
                }
                continue;
            }

            Matcher detail = DETAIL.matcher(line);
            if (detail.matches() && current >= 0) {
                String text = detail.group(1).trim();
                MavenCompilationError previous = errors.get(current);
                if (!text.isEmpty() && !previous.message().contains(text)) {
                    errors.set(current, new MavenCompilationError(
                            previous.file(), previous.line(), previous.column(),
                            previous.message().isEmpty() ? text : previous.message() + "; " + text));
                }
                continue;
            }

            // Any other line ends the current error, so later Maven messages are not attached to it.
            current = -1;
        }
        return List.copyOf(errors);
    }

    /** Shortens paths inside the project to "src/main/java/...", always with '/' separators. */
    private static String displayPath(String sourcePath, Path realRoot) {
        String cleaned = withoutSlashBeforeDrive(sourcePath, WINDOWS);
        Path source;
        try {
            source = Path.of(cleaned);
        } catch (InvalidPathException invalid) {
            // A path the system cannot read must not stop the build report; it is kept as text.
            return cleaned.replace('\\', '/');
        }
        source = realPath(source.isAbsolute() ? source : realRoot.resolve(source));
        if (source.startsWith(realRoot)) {
            return realRoot.relativize(source).toString().replace('\\', '/');
        }
        return source.toString();
    }

    /** On Windows turns Maven's "/C:/x/Y.java" into "C:/x/Y.java"; other paths stay as they are. */
    static String withoutSlashBeforeDrive(String path, boolean windows) {
        if (windows && SLASH_BEFORE_DRIVE.matcher(path).matches()) {
            return path.substring(1);
        }
        return path;
    }

    /**
     * Resolves symbolic links (on macOS /tmp is /private/tmp) so paths written by Maven and the
     * project path compare equal. A missing file keeps its name under its parent's real path.
     */
    static Path realPath(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        try {
            return absolute.toRealPath();
        } catch (IOException missing) {
            Path parent = absolute.getParent();
            if (parent != null) {
                return realPath(parent).resolve(absolute.getFileName());
            }
            return absolute;
        }
    }
}
