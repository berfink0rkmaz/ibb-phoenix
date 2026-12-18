package tr.ibb.phoenix.decompile;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * What a decompiler receives.
 *
 * @param classesJar a JAR holding only the classes to decompile, stored under their package paths
 * @param libraries  JARs the classes depend on; used to resolve types, never decompiled themselves
 * @param sourceName the name of the original JAR, used in error messages instead of temporary paths
 */
public record DecompilationInput(Path classesJar, List<Path> libraries, String sourceName) {

    public DecompilationInput {
        Objects.requireNonNull(classesJar, "classesJar must not be null");
        libraries = List.copyOf(libraries);
        sourceName = sourceName == null ? classesJar.getFileName().toString() : sourceName;
    }

    /** Input for a JAR that is decompiled as it is, without extra libraries. */
    public static DecompilationInput of(Path jar) {
        return new DecompilationInput(jar, List.of(), jar.getFileName().toString());
    }
}
