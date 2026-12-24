package tr.ibb.phoenix.web;

import tr.ibb.phoenix.analysis.MavenCompilationError;
import tr.ibb.phoenix.decompile.DecompilationError;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Problem counts per project file, used for the coloured dots in the file tree.
 * Paths are relative to the project folder and always use '/'.
 *
 * @param errors   javac errors from the Maven build, per source file
 * @param warnings classes the decompiler could not translate cleanly, per source file
 * @param compilationErrors every javac error with its line, for the boxes under code lines
 */
public record FileMarkers(
        Map<String, Integer> errors,
        Map<String, Integer> warnings,
        List<MavenCompilationError> compilationErrors) {
    public static final FileMarkers NONE = new FileMarkers(Map.of(), Map.of());

    static final String SOURCE_ROOT = "src/main/java/";
    private static final String BOOT_CLASSES = "BOOT-INF/classes/";

    public FileMarkers {
        errors = Map.copyOf(errors);
        warnings = Map.copyOf(warnings);
        compilationErrors = List.copyOf(compilationErrors);
    }

    /** Counts only, without the error lines. */
    public FileMarkers(Map<String, Integer> errors, Map<String, Integer> warnings) {
        this(errors, warnings, List.of());
    }

    /** The javac errors of one file, in line order. */
    public List<MavenCompilationError> errorsIn(String path) {
        return compilationErrors.stream()
                .filter(error -> path.equals(error.file()))
                .sorted(java.util.Comparator.comparingInt(MavenCompilationError::line))
                .toList();
    }

    public int errorsOf(String path) {
        return errors.getOrDefault(path, 0);
    }

    public int warningsOf(String path) {
        return warnings.getOrDefault(path, 0);
    }

    public static FileMarkers of(
            List<MavenCompilationError> compilationErrors,
            List<DecompilationError> decompilationErrors) {
        Map<String, Integer> errors = new TreeMap<>();
        for (MavenCompilationError error : compilationErrors) {
            if (error.file() != null && !error.file().isBlank()) {
                errors.merge(error.file(), 1, Integer::sum);
            }
        }
        Map<String, Integer> warnings = new TreeMap<>();
        for (DecompilationError error : decompilationErrors) {
            String source = sourceFileOf(error.entryName());
            if (source != null) {
                warnings.merge(source, 1, Integer::sum);
            }
        }
        return new FileMarkers(errors, warnings, compilationErrors);
    }

    /**
     * "com/acme/Foo$Bar.class" (also under BOOT-INF/classes/) becomes
     * "src/main/java/com/acme/Foo.java", the file the decompiler wrote the class into.
     * Returns null for archive-level errors that name no class.
     */
    static String sourceFileOf(String entryName) {
        if (entryName == null || !entryName.endsWith(".class")) {
            return null;
        }
        String name = entryName.replace('\\', '/');
        if (name.startsWith(BOOT_CLASSES)) {
            name = name.substring(BOOT_CLASSES.length());
        }
        name = name.substring(0, name.length() - ".class".length());
        int slash = name.lastIndexOf('/');
        int inner = name.indexOf('$', slash + 1);
        if (inner > 0) {
            name = name.substring(0, inner);
        }
        return name.isEmpty() ? null : SOURCE_ROOT + name + ".java";
    }
}
