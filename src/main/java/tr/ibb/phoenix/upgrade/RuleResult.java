package tr.ibb.phoenix.upgrade;

import java.util.List;

/**
 * What one rule did. Changed files are not listed here: the before/after diff finds them by
 * comparing {@code before/} and {@code after/} (step 12 of the upgrade plan).
 *
 * @param notes        what it changed
 * @param manualReview what it could not do and a developer should check
 */
public record RuleResult(List<UpgradeNote> notes, List<UpgradeNote> manualReview) {
    public RuleResult {
        notes = List.copyOf(notes);
        manualReview = List.copyOf(manualReview);
    }

    /** A rule that found nothing to do. */
    public static RuleResult empty() {
        return new RuleResult(List.of(), List.of());
    }
}
