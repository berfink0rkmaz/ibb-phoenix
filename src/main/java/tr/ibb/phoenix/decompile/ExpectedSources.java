package tr.ibb.phoenix.decompile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Answers questions about the input JAR that do not depend on the decompiler engine, so CFR and
 * Vineflower are checked against the same list of expected source files.
 */
final class ExpectedSources {
    private static final String BOOT_INF_CLASSES = "BOOT-INF/classes/";
    private static final String META_INF_VERSIONS = "META-INF/versions/";

    private ExpectedSources() {
    }

    /** Returns whether the JAR contains at least one .class entry. */
    static boolean containsClassFiles(Path inputJar) throws IOException {
        try (JarFile jar = new JarFile(inputJar.toFile())) {
            return jar.stream().anyMatch(entry ->
                    !entry.isDirectory() && entry.getName().endsWith(".class"));
        }
    }

    /**
     * Maps every source file a decompiler should produce (for example
     * {@code src/main/java/com/x/A.java}) to the JAR entry it comes from. Inner classes such as
     * {@code A$1} belong to {@code A.java}, so they do not add a file of their own.
     */
    static Map<String, String> expectedSourceFiles(Path inputJar) throws IOException {
        Map<String, String> expected = new TreeMap<>();
        try (JarFile jar = new JarFile(inputJar.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.endsWith(".class")) {
                    continue;
                }
                String classPath = name;
                if (classPath.startsWith(BOOT_INF_CLASSES)) {
                    classPath = classPath.substring(BOOT_INF_CLASSES.length());
                } else if (classPath.startsWith(META_INF_VERSIONS)) {
                    int versionEnd = classPath.indexOf('/', META_INF_VERSIONS.length());
                    if (versionEnd >= 0) {
                        classPath = classPath.substring(versionEnd + 1);
                    }
                }
                classPath = classPath.substring(0, classPath.length() - ".class".length());
                int innerClassSeparator = classPath.indexOf('$');
                if (innerClassSeparator >= 0) {
                    classPath = classPath.substring(0, innerClassSeparator);
                }
                expected.putIfAbsent("src/main/java/" + classPath + ".java", name);
            }
        }
        return expected;
    }
}
