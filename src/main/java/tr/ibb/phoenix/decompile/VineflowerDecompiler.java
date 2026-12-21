package tr.ibb.phoenix.decompile;

import org.jetbrains.java.decompiler.main.decompiler.DirectoryResultSaver;
import org.jetbrains.java.decompiler.main.extern.IFernflowerLogger;
import org.jetbrains.java.decompiler.main.extern.IFernflowerPreferences;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Decompiles JAR classes with Vineflower and records per-class output or errors.
 */
@Component
public class VineflowerDecompiler implements Decompiler {
    @Override
    public String getName() {
        return "Vineflower";
    }

    @Override
    public DecompilationResult decompile(DecompilationInput input, Path outputDirectory) {
        Path inputJar = input == null ? null : input.classesJar();
        String sourceName = input == null ? "" : input.sourceName();
        if (inputJar == null || !Files.isRegularFile(inputJar)) {
            return failed(DecompilationErrorType.INVALID_ARCHIVE,
                    sourceName,
                    "Input JAR does not exist or is not a regular file");
        }
        if (outputDirectory == null) {
            return failed(DecompilationErrorType.OUTPUT_IO, "",
                    "Output directory must not be null");
        }

        try {
            if (!ExpectedSources.containsClassFiles(inputJar)) {
                return failed(DecompilationErrorType.INVALID_ARCHIVE,
                        sourceName, "Input JAR contains no class files");
            }
        } catch (IOException exception) {
            return failed(DecompilationErrorType.INVALID_ARCHIVE,
                    sourceName, messageOf(exception));
        }

        Path outputRoot = outputDirectory.toAbsolutePath().normalize()
                .resolve("src/main/java");
        try {
            Files.createDirectories(outputRoot);
        } catch (IOException exception) {
            return failed(DecompilationErrorType.OUTPUT_IO,
                    outputRoot.toString(), messageOf(exception));
        }

        CollectingLogger logger = new CollectingLogger(sourceName, inputJar.toString());
        List<DecompilationError> errors = new ArrayList<>();
        try {
            org.jetbrains.java.decompiler.api.Decompiler.builder()
                    .inputs(inputJar.toAbsolutePath().toFile())
                    // Libraries only resolve types used by the classes; they are not decompiled.
                    .libraries(input.libraries().stream()
                            .map(library -> library.toAbsolutePath().toFile())
                            .toArray(File[]::new))
                    .output(new DirectoryResultSaver(outputRoot.toFile()))
                    .logger(logger)
                    .option(IFernflowerPreferences.SKIP_EXTRA_FILES, true)
                    .build()
                    .decompile();
        } catch (RuntimeException exception) {
            errors.add(new DecompilationError(sourceName,
                    DecompilationErrorType.ENGINE, messageOf(exception)));
        }
        errors.addAll(logger.errors);

        Map<String, String> expected;
        try {
            expected = ExpectedSources.expectedSourceFiles(inputJar);
        } catch (IOException exception) {
            errors.add(new DecompilationError(sourceName,
                    DecompilationErrorType.INVALID_ARCHIVE, messageOf(exception)));
            return DecompilationResult.failed(getName(), errors);
        }

        List<String> generated = new ArrayList<>();
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            Path sourceFile = outputDirectory.toAbsolutePath().normalize().resolve(entry.getKey());
            if (Files.isRegularFile(sourceFile)) {
                generated.add(entry.getKey());
                try {
                    if (DecompilationFailureMarker.present(Files.readString(sourceFile))) {
                        errors.add(new DecompilationError(
                                entry.getValue(),
                                DecompilationErrorType.CLASS_DECOMPILATION,
                                "Generated source contains a decompilation failure marker"));
                    }
                } catch (IOException exception) {
                    errors.add(new DecompilationError(
                            entry.getValue(),
                            DecompilationErrorType.OUTPUT_IO,
                            messageOf(exception)));
                }
            } else {
                errors.add(new DecompilationError(entry.getValue(),
                        DecompilationErrorType.CLASS_DECOMPILATION,
                        "Vineflower did not produce a source file for this class"));
            }
        }

        if (generated.isEmpty() && errors.isEmpty()) {
            errors.add(new DecompilationError(sourceName,
                    DecompilationErrorType.ENGINE,
                    "Vineflower did not produce any Java source files"));
        }
        if (errors.isEmpty()) {
            return DecompilationResult.success(getName(), generated);
        }
        if (!generated.isEmpty()) {
            return DecompilationResult.partialSuccess(getName(), generated, errors);
        }
        return DecompilationResult.failed(getName(), errors);
    }

    private static DecompilationResult failed(
            DecompilationErrorType type, String entry, String message) {
        return DecompilationResult.failed("Vineflower", List.of(
                new DecompilationError(entry, type,
                        message == null ? type.name() : message)));
    }

    private static String messageOf(Throwable exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank()
                ? exception.getClass().getSimpleName() : message;
    }

    /** Associates Vineflower errors with the class being processed when possible. */
    private static final class CollectingLogger extends IFernflowerLogger {
        private final List<DecompilationError> errors = new CopyOnWriteArrayList<>();
        private final ThreadLocal<String> currentClass = new ThreadLocal<>();
        private final String sourceName;
        private final String workspaceJar;

        /**
         * @param sourceName   the original JAR name, shown instead of the temporary mini-JAR
         * @param workspaceJar path of the temporary mini-JAR, which Vineflower puts into messages
         */
        private CollectingLogger(String sourceName, String workspaceJar) {
            this.sourceName = sourceName;
            this.workspaceJar = workspaceJar;
        }

        @Override
        public void writeMessage(String message, Severity severity) {
            record(message, null, severity);
        }

        @Override
        public void writeMessage(String message, Severity severity, Throwable throwable) {
            record(message, throwable, severity);
        }

        @Override
        public void startProcessingClass(String className) {
            currentClass.set(className);
        }

        @Override
        public void endProcessingClass() {
            currentClass.remove();
        }

        private void record(String message, Throwable throwable, Severity severity) {
            if (severity != Severity.ERROR) {
                return;
            }
            String className = currentClass.get();
            String detail = throwable == null ? message
                    : message + ": " + messageOf(throwable);
            if (detail != null && workspaceJar != null && !workspaceJar.isEmpty()) {
                detail = detail.replace(workspaceJar, sourceName);
            }
            // Errors outside a class (for example while reading the archive) belong to the JAR itself.
            errors.add(new DecompilationError(className == null ? sourceName : className,
                    className == null ? DecompilationErrorType.ENGINE
                            : DecompilationErrorType.CLASS_DECOMPILATION,
                    detail == null ? "Vineflower error" : detail));
        }
    }
}
