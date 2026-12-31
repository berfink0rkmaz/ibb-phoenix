package tr.ibb.phoenix.upgrade;

/**
 * One thing a rule did, or one thing a developer should check by hand.
 *
 * @param step    the step, e.g. "8→11"; null for a conversion rule or for reading the sources
 * @param rule    the rule's name
 * @param file    path from the project folder, '/' separated; null when the note is not about one file
 * @param line    line in the file; null when not known
 * @param message what happened, in plain Turkish
 */
public record UpgradeNote(String step, String rule, String file, Integer line, String message) {
}
