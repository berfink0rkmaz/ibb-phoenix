package tr.ibb.phoenix.archive;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Objects;

/**
 * One class written by the application's developers.
 *
 * @param jarEntry the entry name inside the JAR, e.g. {@code BOOT-INF/classes/com/x/A.class}
 * @param path     the same class without archive prefixes, e.g. {@code com/x/A.class}
 */
public record ApplicationClassEntry(String jarEntry, String path) {

    public ApplicationClassEntry {
        Objects.requireNonNull(jarEntry, "jarEntry must not be null");
        Objects.requireNonNull(path, "path must not be null");
    }

    /** Fully qualified class name, e.g. {@code com.x.A} or {@code com.x.A$1}. */
    @JsonProperty("className")
    public String className() {
        return path.substring(0, path.length() - ".class".length()).replace('/', '.');
    }

    /**
     * Whether this is a class a developer would count: inner classes ({@code A$1}) belong to
     * their outer class, and package-info / module-info only describe packages and modules.
     */
    @JsonProperty("topLevel")
    public boolean topLevel() {
        return isTopLevelClassName(className());
    }

    /** Applies the {@link #topLevel()} rule to a fully qualified class name. */
    public static boolean isTopLevelClassName(String className) {
        String simpleName = className.substring(className.lastIndexOf('.') + 1);
        return !className.contains("$")
                && !simpleName.equals("package-info")
                && !simpleName.equals("module-info");
    }
}
