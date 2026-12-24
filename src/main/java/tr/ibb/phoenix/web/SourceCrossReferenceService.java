package tr.ibb.phoenix.web;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * "Nerede Kullanılmış?": finds where a class of the recovered project is used in the other
 * source files, as an import, as a field (injected dependency) or in a call.
 *
 * <p>The decompiled sources are read line by line with regular expressions; there is no full
 * Java parser. Comments and string literals are blanked out first so they never count as a use.
 * This is enough for decompiler output, which is regularly formatted, but it is a heuristic:
 * a class with the same simple name from another package can be counted when the file imports
 * that package with a wildcard.
 */
@Service
public class SourceCrossReferenceService {
    static final String SOURCE_ROOT = "src/main/java";
    /** Stops a very large project from turning one click into a long scan. */
    static final int MAX_RESULTS = 500;

    public enum UsageKind { IMPORT, FIELD, CALL }

    /**
     * @param path    the using file, from the project folder, with '/' separators
     * @param line    1-based line number
     * @param snippet the trimmed source line
     */
    public record Usage(UsageKind kind, String path, int line, String snippet) {
    }

    /**
     * @param className fully qualified name of the class the file declares, e.g. "com.acme.Foo"
     * @param truncated true when more than {@link #MAX_RESULTS} uses were found
     */
    public record UsageReport(String className, List<Usage> usages, boolean truncated) {
    }

    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;");

    /**
     * @param projectRoot the generated project folder
     * @param classFile   the class's source file, already checked to be inside the project
     */
    public UsageReport findUsages(Path projectRoot, Path classFile) throws IOException {
        Path root = projectRoot.toAbsolutePath().normalize();
        Path sources = root.resolve(SOURCE_ROOT);
        String simpleName = classFile.getFileName().toString().replaceFirst("\\.java$", "");
        String packageName = packageOf(Files.readAllLines(classFile, StandardCharsets.UTF_8));
        String qualifiedName = packageName.isEmpty() ? simpleName : packageName + "." + simpleName;
        if (!Files.isDirectory(sources)) {
            return new UsageReport(qualifiedName, List.of(), false);
        }

        ClassMatcher matcher = new ClassMatcher(simpleName, packageName);
        List<Usage> usages = new ArrayList<>();
        boolean truncated = false;
        List<Path> files;
        try (Stream<Path> walk = Files.walk(sources)) {
            files = walk.filter(path -> path.toString().endsWith(".java"))
                    .filter(Files::isRegularFile)
                    .filter(path -> !path.toAbsolutePath().normalize().equals(classFile.toAbsolutePath().normalize()))
                    .sorted()
                    .toList();
        }
        for (Path file : files) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            String relative = root.relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
            for (Usage usage : matcher.scan(relative, lines)) {
                if (usages.size() == MAX_RESULTS) {
                    truncated = true;
                    break;
                }
                usages.add(usage);
            }
            if (truncated) {
                break;
            }
        }
        return new UsageReport(qualifiedName, usages, truncated);
    }

    static String packageOf(List<String> lines) {
        for (String line : CodeText.withoutCommentsAndStrings(lines)) {
            Matcher matcher = PACKAGE.matcher(line);
            if (matcher.find()) {
                return matcher.group(1);
            }
        }
        return "";
    }

    /** The line-by-line rules for one target class. */
    static final class ClassMatcher {
        private final String simpleName;
        private final String packageName;
        private final String qualifiedName;
        private final Pattern explicitImport;
        private final Pattern wildcardImport;
        private final Pattern nameUse;
        private final Pattern declaration;
        private final Pattern staticCall;

        ClassMatcher(String simpleName, String packageName) {
            this.simpleName = simpleName;
            this.packageName = packageName;
            this.qualifiedName = packageName.isEmpty() ? simpleName : packageName + "." + simpleName;
            String q = Pattern.quote(qualifiedName);
            String s = Pattern.quote(simpleName);
            explicitImport = Pattern.compile("^\\s*import\\s+(?:static\\s+)?" + q + "(?:\\.[\\w*]+)?\\s*;");
            wildcardImport = Pattern.compile("^\\s*import\\s+" + Pattern.quote(packageName) + "\\.\\*\\s*;");
            // The class name as a whole word, also written with its package.
            nameUse = Pattern.compile("(?<![\\w$.])(?:" + q + "|" + s + ")(?![\\w$])");
            // "Foo name", "List<Foo> name", "Foo[] name" followed by =, ;, , or ) — a variable of this type.
            declaration = Pattern.compile("(?<![\\w$.])(?:" + q + "|" + s + ")(?:<[^;()]*>)?(?:\\[\\])*\\s+([A-Za-z_$][\\w$]*)\\s*(?=[=;,)])"
                    + "|<(?:[^<>;()]*[,\\s])?(?:" + q + "|" + s + ")(?:\\[\\])*>\\s*(?:\\[\\])*\\s+([A-Za-z_$][\\w$]*)\\s*(?=[=;,)])");
            staticCall = Pattern.compile("(?<![\\w$.])(?:" + q + "|" + s + ")\\s*(?:\\.\\s*[A-Za-z_$][\\w$]*\\s*\\(|::)"
                    + "|\\bnew\\s+(?:" + q + "|" + s + ")\\s*[(<\\[]");
        }

        List<Usage> scan(String path, List<String> originalLines) {
            List<String> lines = CodeText.withoutCommentsAndStrings(originalLines);
            if (!seesTheClass(lines)) {
                return List.of();
            }
            List<Usage> usages = new ArrayList<>();
            Set<String> variables = new LinkedHashSet<>();
            int depth = 0;
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String snippet = originalLines.get(i).strip();
                if (explicitImport.matcher(line).find() || wildcardImport.matcher(line).find()) {
                    usages.add(new Usage(UsageKind.IMPORT, path, i + 1, snippet));
                } else if (!line.stripLeading().startsWith("import ") && !line.stripLeading().startsWith("package ")) {
                    Matcher declared = declaration.matcher(line);
                    boolean field = false;
                    while (declared.find()) {
                        String name = declared.group(1) != null ? declared.group(1) : declared.group(2);
                        variables.add(name);
                        // Depth 1 is the class body: a declaration there is a field, unless it is a
                        // parameter of a method or constructor, which has "(" before it.
                        if (depth == 1 && line.lastIndexOf('(', declared.start()) < 0) {
                            field = true;
                        }
                    }
                    if (field) {
                        usages.add(new Usage(UsageKind.FIELD, path, i + 1, snippet));
                    } else if (staticCall.matcher(line).find() || callsAVariable(line, variables)) {
                        usages.add(new Usage(UsageKind.CALL, path, i + 1, snippet));
                    }
                }
                depth += braceBalance(line);
            }
            return usages;
        }

        /** Same package, an import of the class or its package, or a fully qualified use. */
        private boolean seesTheClass(List<String> lines) {
            boolean samePackage = packageOf(lines).equals(packageName);
            boolean mentioned = false;
            for (String line : lines) {
                if (explicitImport.matcher(line).find() || wildcardImport.matcher(line).find()
                        || line.contains(qualifiedName) && !packageName.isEmpty()) {
                    return true;
                }
                mentioned |= nameUse.matcher(line).find();
            }
            return samePackage && mentioned;
        }

        private static boolean callsAVariable(String line, Set<String> variables) {
            for (String variable : variables) {
                if (Pattern.compile("(?<![\\w$])(?:this\\.)?" + Pattern.quote(variable) + "\\s*\\.\\s*[A-Za-z_$][\\w$]*\\s*\\(")
                        .matcher(line).find()) {
                    return true;
                }
            }
            return false;
        }

        private static int braceBalance(String line) {
            int balance = 0;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '{') {
                    balance++;
                } else if (c == '}') {
                    balance--;
                }
            }
            return balance;
        }
    }

    /** Blanks out comments, string and char literals while keeping every line and column. */
    static final class CodeText {
        private CodeText() {
        }

        static List<String> withoutCommentsAndStrings(List<String> lines) {
            List<String> result = new ArrayList<>(lines.size());
            boolean inBlockComment = false;
            for (String line : lines) {
                StringBuilder out = new StringBuilder(line.length());
                int i = 0;
                while (i < line.length()) {
                    char c = line.charAt(i);
                    char next = i + 1 < line.length() ? line.charAt(i + 1) : 0;
                    if (inBlockComment) {
                        if (c == '*' && next == '/') {
                            inBlockComment = false;
                            out.append("  ");
                            i += 2;
                        } else {
                            out.append(' ');
                            i++;
                        }
                    } else if (c == '/' && next == '*') {
                        inBlockComment = true;
                        out.append("  ");
                        i += 2;
                    } else if (c == '/' && next == '/') {
                        out.append(" ".repeat(line.length() - i));
                        break;
                    } else if (c == '"' || c == '\'') {
                        out.append(c);
                        i++;
                        while (i < line.length() && line.charAt(i) != c) {
                            if (line.charAt(i) == '\\' && i + 1 < line.length()) {
                                out.append("  ");
                                i += 2;
                            } else {
                                out.append(' ');
                                i++;
                            }
                        }
                        if (i < line.length()) {
                            out.append(c);
                            i++;
                        }
                    } else {
                        out.append(c);
                        i++;
                    }
                }
                result.add(out.toString());
            }
            return result;
        }
    }
}
