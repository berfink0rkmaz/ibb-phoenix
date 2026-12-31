package tr.ibb.phoenix.upgrade;

import java.nio.file.Path;

/**
 * What a rule sees while it runs.
 *
 * @param projectDirectory the {@code after/} copy the rule changes
 * @param source           the release the whole conversion starts from
 * @param target           the release the whole conversion ends at
 * @param step             the step being run; null for a conversion rule
 * @param sources          reads and writes the project's Java files
 * @param ruleName         the running rule's name, put on the notes it makes
 */
public record UpgradeContext(Path projectDirectory, int source, int target, UpgradeStep step,
                             JavaSources sources, String ruleName) {

    /** A note stamped with this step and rule; file and line may be null. */
    public UpgradeNote note(String file, Integer line, String message) {
        return new UpgradeNote(step == null ? null : step.toString(), ruleName, file, line, message);
    }
}
