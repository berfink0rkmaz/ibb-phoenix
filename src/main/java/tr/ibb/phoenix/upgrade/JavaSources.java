package tr.ibb.phoenix.upgrade;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Problem;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.printer.lexicalpreservation.LexicalPreservingPrinter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads and writes the Java files of a project with JavaParser, for the rules that change code.
 *
 * <ul>
 *   <li>Files: every {@code .java} under a folder whose path ends in {@code src/main/java} or
 *       {@code src/test/java}, in every module; {@code target/} is skipped.</li>
 *   <li>Files are parsed at the highest release the tool supports (Java 25), so newer syntax such
 *       as records can be read when converting downwards.</li>
 *   <li>A file is read from disk each time it is asked for (no cache), so a rule sees what the
 *       rules before it wrote.</li>
 *   <li>{@link #write} prints only what a rule changed (LexicalPreservingPrinter); the rest of
 *       the file stays as it was, so the before/after diff shows only real changes.</li>
 *   <li>A file that is not valid UTF-8 or cannot be parsed is not changed and goes to the manual
 *       review list once ({@link #problems()}); the conversion goes on.</li>
 * </ul>
 */
public final class JavaSources {
    static final ParserConfiguration.LanguageLevel LANGUAGE_LEVEL = ParserConfiguration.LanguageLevel.JAVA_25;
    static final String RULE_NAME = "Java kaynak okuma";

    private final Path projectDirectory;
    private final JavaParser parser;
    private final Map<String, UpgradeNote> problems = new LinkedHashMap<>();

    public JavaSources(Path projectDirectory) {
        this.projectDirectory = projectDirectory.toAbsolutePath().normalize();
        this.parser = new JavaParser(new ParserConfiguration().setLanguageLevel(LANGUAGE_LEVEL));
    }

    /** The project's Java files, sorted by path. */
    public List<Path> files() throws IOException {
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(projectDirectory, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
                return "target".equals(String.valueOf(directory.getFileName())) && !directory.equals(projectDirectory)
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile() && file.toString().endsWith(".java") && insideSourceFolder(file)) {
                    files.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        return files;
    }

    /** The parsed file, ready to be changed; empty when it cannot be read (see {@link #problems()}). */
    public Optional<CompilationUnit> parse(Path file) throws IOException {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString();
        } catch (CharacterCodingException notUtf8) {
            problem(file, null, "UTF-8 olarak okunamadı; dosya değiştirilmedi");
            return Optional.empty();
        }
        ParseResult<CompilationUnit> result = parser.parse(text);
        if (!result.isSuccessful() || result.getResult().isEmpty()) {
            Problem first = result.getProblems().isEmpty() ? null : result.getProblems().get(0);
            Integer line = first == null ? null : first.getLocation()
                    .flatMap(location -> location.getBegin().getRange())
                    .map(range -> range.begin.line).orElse(null);
            problem(file, line, "Java 25 kurallarıyla ayrıştırılamadı; dosya değiştirilmedi"
                    + (first == null ? "" : ": " + first.getMessage()));
            return Optional.empty();
        }
        CompilationUnit unit = result.getResult().get();
        LexicalPreservingPrinter.setup(unit);
        return Optional.of(unit);
    }

    /**
     * Writes a file parsed with {@link #parse} back. Only the parts the rule changed are printed again.
     *
     * @return true when the file's text changed
     */
    public boolean write(Path file, CompilationUnit unit) throws IOException {
        String updated = LexicalPreservingPrinter.print(unit);
        String current = Files.readString(file, StandardCharsets.UTF_8);
        if (updated.equals(current)) {
            return false;
        }
        Files.writeString(file, updated, StandardCharsets.UTF_8);
        return true;
    }

    /** Path from the project folder, '/' separated, as used in notes. */
    public String relative(Path file) {
        return projectDirectory.relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    /** Files that could not be read or parsed, each once. */
    public List<UpgradeNote> problems() {
        return List.copyOf(problems.values());
    }

    private void problem(Path file, Integer line, String message) {
        String path = relative(file);
        problems.putIfAbsent(path, new UpgradeNote(null, RULE_NAME, path, line, message));
    }

    private boolean insideSourceFolder(Path file) {
        String path = "/" + relative(file);
        return path.contains("/src/main/java/") || path.contains("/src/test/java/");
    }
}
