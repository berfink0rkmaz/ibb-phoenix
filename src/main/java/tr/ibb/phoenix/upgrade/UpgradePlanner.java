package tr.ibb.phoenix.upgrade;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a conversion into steps between neighbouring releases: 8→21 is 8→11, 11→17, 17→21 and
 * 21→8 is 21→17, 17→11, 11→8. Step rules run in these steps; conversion rules (such as writing
 * the target release to pom.xml) run once for the whole conversion, see {@link RuleRegistry}.
 */
final class UpgradePlanner {
    /** The supported releases in order. */
    static final List<Integer> RELEASES = SourceRelease.SUPPORTED.stream().sorted().toList();

    private UpgradePlanner() {
    }

    /** @throws IllegalArgumentException when a release is not supported or both are the same */
    static List<UpgradeStep> plan(int source, int target) {
        int from = RELEASES.indexOf(source);
        int to = RELEASES.indexOf(target);
        if (from < 0) {
            throw new IllegalArgumentException("Kaynak Java sürümü desteklenmiyor: " + source
                    + " (8, 11, 17, 21 veya 25 olmalı)");
        }
        if (to < 0) {
            throw new IllegalArgumentException("Hedef Java sürümü desteklenmiyor: " + target
                    + " (8, 11, 17, 21 veya 25 olmalı)");
        }
        if (from == to) {
            throw new IllegalArgumentException("Kaynak ve hedef sürüm aynı: Java " + source);
        }
        int direction = to > from ? 1 : -1;
        List<UpgradeStep> steps = new ArrayList<>();
        for (int i = from; i != to; i += direction) {
            steps.add(new UpgradeStep(RELEASES.get(i), RELEASES.get(i + direction)));
        }
        return List.copyOf(steps);
    }
}
