package tr.ibb.phoenix.analysis;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Extracts file and source location diagnostics from Maven compiler output. */
final class MavenCompilationErrorParser {
    private static final Pattern DIAGNOSTIC = Pattern.compile(
            "^\\[ERROR]\\s+(.+?\\.java):\\[(\\d+)(?:,(\\d+))?]\\s*(.*)$");
    private static final Pattern DETAIL = Pattern.compile("^\\[ERROR]\\s{2,}(.*)$");

    private MavenCompilationErrorParser() { }

    static List<MavenCompilationError> parse(String output, Path projectRoot) {
        Path normalizedRoot = projectRoot.toAbsolutePath().normalize();
        List<MavenCompilationError> errors = new ArrayList<>();
        String[] lines = output.split("\\R");
        for (String line : lines) {
            Matcher diagnostic = DIAGNOSTIC.matcher(line);
            if (diagnostic.matches()) {
                errors.add(new MavenCompilationError(
                        displayPath(diagnostic.group(1), normalizedRoot),
                        Integer.parseInt(diagnostic.group(2)),
                        diagnostic.group(3) == null ? null : Integer.parseInt(diagnostic.group(3)),
                        diagnostic.group(4).trim()));
                continue;
            }

            Matcher detail = DETAIL.matcher(line);
            if (detail.matches() && !errors.isEmpty()) {
                String text = detail.group(1).trim();
                if (!text.isEmpty()) {
                    int lastIndex = errors.size() - 1;
                    MavenCompilationError previous = errors.get(lastIndex);
                    errors.set(lastIndex, new MavenCompilationError(
                            previous.file(), previous.line(), previous.column(),
                            previous.message().isEmpty() ? text : previous.message() + "; " + text));
                }
            }
        }
        return List.copyOf(errors);
    }

    private static String displayPath(String sourcePath, Path projectRoot) {
        Path source = Path.of(sourcePath);
        source = (source.isAbsolute() ? source : projectRoot.resolve(source)).normalize();
        if (source.startsWith(projectRoot)) {
            return projectRoot.relativize(source).toString().replace('\\', '/');
        }
        return source.toString();
    }
}
