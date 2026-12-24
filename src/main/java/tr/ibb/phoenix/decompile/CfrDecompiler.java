package tr.ibb.phoenix.decompile;

import org.benf.cfr.reader.api.CfrDriver;
import org.benf.cfr.reader.api.OutputSinkFactory;
import org.benf.cfr.reader.api.SinkReturns;
import org.springframework.stereotype.Component;

import java.io.File;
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
import java.util.stream.Collectors;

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
    public DecompilationResult decompile(DecompilationInput input, Path outputDirectory) {
        Path inputJar = input == null ? null : input.classesJar();
        String sourceName = input == null ? "" : input.sourceName();
        if (inputJar == null || !Files.isRegularFile(inputJar)) {
            return failed(
                    DecompilationErrorType.INVALID_ARCHIVE,
                    sourceName,
                    "Input JAR does not exist or is not a regular file");
        }
        if (outputDirectory == null) {
            return failed(
                    DecompilationErrorType.OUTPUT_IO,
                    "",
                    "Output directory must not be null");
        }

        try {
            if (!ExpectedSources.containsClassFiles(inputJar)) {
                return failed(
                        DecompilationErrorType.INVALID_ARCHIVE,
                        sourceName,
                        "Input JAR contains no class files");
            }
        } catch (IOException exception) {
            return failed(
                    DecompilationErrorType.INVALID_ARCHIVE,
                    sourceName,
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
                    .withOptions(options(input))
                    .withOutputSink(sinkFactory)
                    .build();
            driver.analyse(List.of(inputJar.toAbsolutePath().toString()));
        } catch (RuntimeException exception) {
            errors.add(new DecompilationError(
                    sourceName,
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
                            entryNameOf(source.getPackageName(), source.getClassName()),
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
                        entryNameOf(source.getPackageName(), source.getClassName()),
                        DecompilationErrorType.OUTPUT_IO,
                        messageOf(exception)));
            }
        }

        try {
            for (Map.Entry<String, String> expected :
                    ExpectedSources.expectedSourceFiles(inputJar).entrySet()) {
                if (!generatedFiles.contains(expected.getKey())) {
                    errors.add(new DecompilationError(
                            expected.getValue(),
                            DecompilationErrorType.CLASS_DECOMPILATION,
                            "CFR did not produce a source file for this class"));
                }
            }
        } catch (IOException exception) {
            errors.add(new DecompilationError(
                    sourceName,
                    DecompilationErrorType.INVALID_ARCHIVE,
                    messageOf(exception)));
        }

        if (generatedFiles.isEmpty() && errors.isEmpty()) {
            errors.add(new DecompilationError(
                    sourceName,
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

    /**
     * The class file a CFR source came from, such as "com/acme/Foo.class". CFR names only the
     * class; Vineflower and the "did not produce" check already use this archive form, so the
     * studio can find the source file of every decompiler error.
     */
    static String entryNameOf(String packageName, String className) {
        String name = className == null ? "" : className;
        return packageName == null || packageName.isBlank()
                ? name + ".class"
                : packageName.replace('.', '/') + "/" + name + ".class";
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

    /** Libraries are given as CFR's extra class path: used to resolve types, not decompiled. */
    private static Map<String, String> options(DecompilationInput input) {
        if (input.libraries().isEmpty()) {
            return Map.of();
        }
        return Map.of("extraclasspath", input.libraries().stream()
                .map(library -> library.toAbsolutePath().toString())
                .collect(Collectors.joining(File.pathSeparator)));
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
