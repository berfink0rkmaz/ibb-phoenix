package tr.ibb.phoenix.upgrade;

/**
 * One move between two neighbouring releases of 8, 11, 17, 21, 25, upwards (8→11) or
 * downwards (11→8). A step rule belongs to exactly one step: the release boundary where the
 * feature it handles came into or left the language or the JDK.
 */
public record UpgradeStep(int from, int to) {
    public boolean upward() {
        return to > from;
    }

    /** "8→11", as shown in notes and error messages. */
    @Override
    public String toString() {
        return from + "→" + to;
    }
}
