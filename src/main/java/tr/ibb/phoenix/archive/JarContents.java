package tr.ibb.phoenix.archive;

import java.util.List;

/**
 * Lists the class files, resources and META-INF entries found in a JAR.
 */
public record JarContents(
        String jarName,
        List<String> classFiles,
        List<String> resourceFiles,
        List<String> metaInfEntries) {

    public JarContents {
        classFiles = List.copyOf(classFiles);
        resourceFiles = List.copyOf(resourceFiles);
        metaInfEntries = List.copyOf(metaInfEntries);
    }
}
