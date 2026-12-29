package tr.ibb.phoenix.upgrade;

/** Where a Java version conversion is; the names are the ones the upgrade page reads. */
public enum UpgradeState {
    /** The project is copied in, no conversion has been started yet. */
    NONE,
    /** The rules and the Maven build are running. */
    RUNNING,
    /** The conversion finished; the result can be viewed and downloaded. */
    READY,
    /** The conversion stopped with an error. */
    FAILED
}
