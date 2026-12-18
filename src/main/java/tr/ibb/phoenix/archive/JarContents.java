package tr.ibb.phoenix.archive;

import java.util.List;

/**
 * Lists everything found in a JAR and, separately, the classes written by the application.
 *
 * @param classFiles              every .class entry outside META-INF, exactly as stored in the JAR
 * @param applicationClasses      the developer's classes (see {@link ApplicationClassLocator})
 * @param skippedVersionedClasses Java-version-specific copies under META-INF/versions that were left out
 */
public record JarContents(
        String jarName,
        List<String> classFiles,
        List<String> resourceFiles,
        List<String> metaInfEntries,
        List<ApplicationClassEntry> applicationClasses,
        List<String> skippedVersionedClasses) {

    public JarContents {
        classFiles = List.copyOf(classFiles);
        resourceFiles = List.copyOf(resourceFiles);
        metaInfEntries = List.copyOf(metaInfEntries);
        applicationClasses = List.copyOf(applicationClasses);
        skippedVersionedClasses = List.copyOf(skippedVersionedClasses);
    }
}
