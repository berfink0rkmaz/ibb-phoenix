package tr.ibb.phoenix.analysis;

import java.nio.file.Path;
import java.util.Map;

/**
 * The JDK Maven is started with for one recovered project.
 *
 * @param javaHome    the JDK put into JAVA_HOME, or {@code null} to keep the user's JAVA_HOME
 * @param description one Turkish line for the Maven console and the summary report
 */
public record BuildJdk(Path javaHome, String description) {

    /** Puts the chosen JDK into the environment of the Maven process. */
    public void applyTo(Map<String, String> environment) {
        if (javaHome != null) {
            environment.put("JAVA_HOME", javaHome.toString());
        }
    }

    /** The line written at the top of the Maven console. */
    public String consoleLine() {
        return "[phoenix] Derleme JDK'sı: " + description;
    }
}
