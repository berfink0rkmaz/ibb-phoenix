package tr.ibb.phoenix.analysis;

/** A compiler diagnostic tied to the generated Java source file and source location. */
public record MavenCompilationError(String file, int line, Integer column, String message) { }
