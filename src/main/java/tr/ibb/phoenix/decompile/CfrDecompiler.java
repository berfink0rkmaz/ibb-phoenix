package tr.ibb.phoenix.decompile;

import org.benf.cfr.reader.api.CfrDriver;
import org.benf.cfr.reader.api.OutputSinkFactory;
import org.benf.cfr.reader.api.SinkReturns;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Decompiles JAR classes with CFR and records per-class output or errors.
 */
@Component
public class CfrDecompiler implements Decompiler {
    @Override
    public String getName() {
        return "CFR";
    }

    @Override
    public DecompilationResult decompile(Path inputJar, Path outputDirectory) {
        if (inputJar == null || !Files.isRegularFile(inputJar)) {
            return failed(
                    DecompilationErrorType.INVALID_ARCHIVE,
                    inputJar == null ? "" : inputJar.toString(),
                    "Input JAR does not exist or is not a regular file");
        }
        if (outputDirectory == null) {
            return failed(
                    DecompilationErrorType.OUTPUT_IO,
                    "",
                    "Output directory must not be null");
        }

        try {
            if (!containsClassFiles(inputJar)) {
                return failed(
                        DecompilationErrorType.INVALID_ARCHIVE,
                        inputJar.toString(),
                        "Input JAR contains no class files");
            }
        } catch (IOException exception) {
            return failed(
                    DecompilationErrorType.INVALID_ARCHIVE,
                    inputJar.toString(),
                    exception.getMessage());
        }

        Path sourceRoot = outputDirectory.toAbsolutePath()
                .normalize()
                .resolve("src/main/java");
        try {
            Files.createDirectories(sourceRoot);
        } catch (IOException exception) {
            return failed(
                    DecompilationErrorType.OUTPUT_IO,
                    sourceRoot.toString(),
                    exception.getMessage());
        }

        CollectingSinkFactory sinkFactory = new CollectingSinkFactory();
        List<DecompilationError> errors = new ArrayList<>();
        Set<String> generatedFiles = new LinkedHashSet<>();
        try {
            CfrDriver driver = new CfrDriver.Builder()
                    .withOutputSink(sinkFactory)
                    .build();
            driver.analyse(List.of(inputJar.toAbsolutePath().toString()));
        } catch (RuntimeException exception) {
            errors.add(new DecompilationError(
                    inputJar.toString(),
                    DecompilationErrorType.ENGINE,
                    messageOf(exception)));
        }

        errors.addAll(sinkFactory.errors);
        for (SinkReturns.Decompiled source : sinkFactory.sources) {
            try {
                Path target = sourcePath(sourceRoot, source);
                Files.createDirectories(target.getParent());
                String javaSource = source.getJava();
                Files.writeString(target, javaSource, StandardCharsets.UTF_8);
                if (DecompilationFailureMarker.present(javaSource)) {
                    errors.add(new DecompilationError(
                            source.getClassName(),
                            DecompilationErrorType.CLASS_DECOMPILATION,
                            "Generated source contains a decompilation failure marker"));
                }
                generatedFiles.add(outputDirectory.toAbsolutePath()
                        .normalize()
                        .relativize(target)
                        .toString()
                        .replace(target.getFileSystem().getSeparator(), "/"));
            } catch (IOException | IllegalArgumentException exception) {
                errors.add(new DecompilationError(
                        source.getClassName(),
                        DecompilationErrorType.OUTPUT_IO,
                        messageOf(exception)));
            }
        }

        try {
            for (Map.Entry<String, String> expected :
                    expectedSourceFiles(inputJar).entrySet()) {
                if (!generatedFiles.contains(expected.getKey())) {
                    errors.add(new DecompilationError(
                            expected.getValue(),
                            DecompilationErrorType.CLASS_DECOMPILATION,
                            "CFR did not produce a source file for this class"));
                }
            }
        } catch (IOException exception) {
            errors.add(new DecompilationError(
                    inputJar.toString(),
                    DecompilationErrorType.INVALID_ARCHIVE,
                    messageOf(exception)));
        }

        if (generatedFiles.isEmpty() && errors.isEmpty()) {
            errors.add(new DecompilationError(
                    inputJar.toString(),
                    DecompilationErrorType.ENGINE,
                    "CFR did not produce any Java source files"));
        }

        if (errors.isEmpty()) {
            return DecompilationResult.success(getName(), List.copyOf(generatedFiles));
        }
        if (!generatedFiles.isEmpty()) {
            return DecompilationResult.partialSuccess(
                    getName(),
                    List.copyOf(generatedFiles),
                    errors);
        }
        return DecompilationResult.failed(getName(), errors);
    }

    private static Path sourcePath(
            Path sourceRoot,
            SinkReturns.Decompiled source) throws IOException {
        String packageName = source.getPackageName();
        String className = source.getClassName();
        if (className == null || className.isBlank()) {
            throw new IOException("CFR returned a blank class name");
        }

        Path packagePath = sourceRoot;
        if (packageName != null && !packageName.isBlank()) {
            packagePath = sourceRoot.resolve(packageName.replace('.', '/')).normalize();
        }
        Path target = packagePath.resolve(className + ".java").normalize();
        if (!target.startsWith(sourceRoot)) {
            throw new IOException("CFR returned an unsafe source path");
        }
        return target;
    }

    private static boolean containsClassFiles(Path inputJar) throws IOException {
        try (JarFile jarFile = new JarFile(inputJar.toFile())) {
            return jarFile.stream()
                    .filter(entry -> !entry.isDirectory())
                    .map(JarEntry::getName)
                    .anyMatch(name -> name.endsWith(".class"));
        }
    }

    private static Map<String, String> expectedSourceFiles(Path inputJar)
            throws IOException {
        Map<String, String> expected = new TreeMap<>();
        try (JarFile jarFile = new JarFile(inputJar.toFile())) {
            var entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String entryName = entry.getName();
                if (entry.isDirectory() || !entryName.endsWith(".class")) {
                    continue;
                }

                String classPath = entryName;
                if (classPath.startsWith("BOOT-INF/classes/")) {
                    classPath = classPath.substring("BOOT-INF/classes/".length());
                } else if (classPath.startsWith("META-INF/versions/")) {
                    int versionEnd = classPath.indexOf('/', "META-INF/versions/".length());
                    if (versionEnd >= 0) {
                        classPath = classPath.substring(versionEnd + 1);
                    }
                }

                classPath = classPath.substring(0, classPath.length() - ".class".length());
                int innerClassSeparator = classPath.indexOf('$');
                if (innerClassSeparator >= 0) {
                    classPath = classPath.substring(0, innerClassSeparator);
                }
                String outputPath = "src/main/java/" + classPath + ".java";
                expected.putIfAbsent(outputPath, entryName);
            }
        }
        return expected;
    }

    private static DecompilationResult failed(
            DecompilationErrorType type,
            String entryName,
            String message) {
        return DecompilationResult.failed(
                "CFR",
                List.of(new DecompilationError(
                        entryName,
                        type,
                        message == null ? type.name() : message)));
    }

    private static String messageOf(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank()
                ? exception.getClass().getSimpleName()
                : message;
    }

    /** Captures CFR output so files and errors can be written into the project tree. */
    private static final class CollectingSinkFactory implements OutputSinkFactory {
        private final List<SinkReturns.Decompiled> sources = new ArrayList<>();
        private final List<DecompilationError> errors = new ArrayList<>();

        @Override
        public List<SinkClass> getSupportedSinks(
                SinkType sinkType,
                Collection<SinkClass> available) {
            SinkClass preferred = switch (sinkType) {
                case JAVA -> SinkClass.DECOMPILED;
                case EXCEPTION -> SinkClass.EXCEPTION_MESSAGE;
                default -> SinkClass.STRING;
            };
            return available.contains(preferred)
                    ? List.of(preferred)
                    : List.of(SinkClass.STRING);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> Sink<T> getSink(SinkType sinkType, SinkClass sinkClass) {
            if (sinkType == SinkType.JAVA && sinkClass == SinkClass.DECOMPILED) {
                return (Sink<T>) (Sink<SinkReturns.Decompiled>) sources::add;
            }
            if (sinkType == SinkType.EXCEPTION
                    && sinkClass == SinkClass.EXCEPTION_MESSAGE) {
                return (Sink<T>) (Sink<SinkReturns.ExceptionMessage>) exception ->
                        errors.add(new DecompilationError(
                                exception.getPath(),
                                DecompilationErrorType.CLASS_DECOMPILATION,
                                exception.getMessage()));
            }
            return ignored -> {
                // Ignore summaries and progress messages.
            };
        }
    }
}
