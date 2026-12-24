package tr.ibb.phoenix.web;

/** What a web job does with the uploaded JAR. */
public enum WebJobProfile {
    /** All six stages: analysis, decompile, Maven project, mvn clean compile and report. */
    FULL("Tam Kurtarma & Maven Derlemesi"),
    /** Only the archive and bytecode analysis, which takes a few seconds. */
    QUICK("Hızlı Mimari Röntgen");

    private final String label;

    WebJobProfile(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
