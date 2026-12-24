package tr.ibb.phoenix.analysis;

/** The six steps of one JAR recovery, in the order they run. */
public enum RecoveryStage {
    /** Read the archive: its type, application classes and launcher classes. */
    ARCHIVE,
    /** Bytecode analysis, library detection and Artifactory lookups. */
    ANALYSIS,
    /** Turn the application classes back into Java source. */
    DECOMPILE,
    /** Write resources, pom.xml, settings.xml and the project files. */
    PROJECT,
    /** Run mvn clean compile on the generated project. */
    BUILD,
    /** Write the summary report. */
    REPORT
}
