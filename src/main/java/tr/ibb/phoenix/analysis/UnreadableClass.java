package tr.ibb.phoenix.analysis;

/**
 * A class file that could not be parsed, for example because its bytes are damaged.
 *
 * @param className the class name taken from the file path, e.g. {@code com.app.Broken}
 * @param jarEntry  the entry name inside the JAR
 * @param reason    why reading failed
 */
public record UnreadableClass(String className, String jarEntry, String reason) {
}
