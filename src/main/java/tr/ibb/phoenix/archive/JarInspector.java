package tr.ibb.phoenix.archive;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Objects;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Lists the class files, resources and metadata entries contained in a JAR.
 */
@Component
public class JarInspector {
    private final ObjectMapper objectMapper;

    public JarInspector() {
        this.objectMapper = new ObjectMapper()
                .enable(SerializationFeature.INDENT_OUTPUT);
    }

    /** Separates archive entries into classes, resources and META-INF files, and finds the application classes. */
    public JarContents inspect(Path jarPath) throws IOException {
        Objects.requireNonNull(jarPath, "jarPath must not be null");
        if (!Files.isRegularFile(jarPath)) {
            throw new IOException("JAR file does not exist: " + jarPath);
        }

        List<String> classFiles = new ArrayList<>();
        List<String> resourceFiles = new ArrayList<>();
        List<String> metaInfEntries = new ArrayList<>();
        ApplicationClassLocator.Result application;

        try (JarFile jarFile = new JarFile(jarPath.toFile())) {
            application = ApplicationClassLocator.locate(jarFile);
            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }

                String entryName = entry.getName();
                // Keep manifest and signature files separate from application resources.
                if (entryName.startsWith("META-INF/")) {
                    metaInfEntries.add(entryName);
                } else if (entryName.endsWith(".class")) {
                    classFiles.add(entryName);
                } else {
                    resourceFiles.add(entryName);
                }
            }
        }

        Collections.sort(classFiles);
        Collections.sort(resourceFiles);
        Collections.sort(metaInfEntries);
        return new JarContents(
                jarPath.getFileName().toString(),
                classFiles,
                resourceFiles,
                metaInfEntries,
                application.classes(),
                application.skippedVersionedEntries());
    }

    /** Returns the inventory as readable JSON. */
    public String inspectAsJson(Path jarPath) throws IOException {
        try {
            return objectMapper.writeValueAsString(inspect(jarPath));
        } catch (JsonProcessingException exception) {
            throw new IOException("Could not serialize JAR inventory as JSON", exception);
        }
    }
}
