package tr.ibb.phoenix.upgrade;

import java.util.List;
import java.util.Map;

/**
 * The rule set. Step rules are listed under the one step they belong to and run only there;
 * conversion rules run once, after all steps, in list order. The rule that writes the target
 * release to pom.xml goes last in the conversion list, so pom.xml changes once, at the end.
 */
public final class RuleRegistry {
    private final Map<UpgradeStep, List<UpgradeRule>> stepRules;
    private final List<UpgradeRule> conversionRules;

    RuleRegistry(Map<UpgradeStep, List<UpgradeRule>> stepRules, List<UpgradeRule> conversionRules) {
        this.stepRules = Map.copyOf(stepRules);
        this.conversionRules = List.copyOf(conversionRules);
    }

    /** The rules of the tool. Empty for now: the rules come in steps 5–10 of the upgrade plan. */
    public static RuleRegistry standard() {
        return new RuleRegistry(Map.of(), List.of());
    }

    List<UpgradeRule> forStep(UpgradeStep step) {
        return stepRules.getOrDefault(step, List.of());
    }

    List<UpgradeRule> conversionRules() {
        return conversionRules;
    }
}
