package tr.ibb.phoenix.upgrade;

import java.util.ArrayList;
import java.util.List;

/**
 * Runs a conversion on a job's {@code after/} copy: first the step rules, step by step
 * ({@link UpgradePlanner}), then the conversion rules once, with the pom.xml target release last.
 * Nothing is built here; the project is compiled once, at the end, with the target JDK (step 11 of
 * the upgrade plan).
 *
 * <p>When a rule throws, the rules after it do not run, the job becomes FAILED and its message
 * says which step and rule failed; what was collected until then is kept on the job.
 */
public final class JavaUpgradeService {
    private final RuleRegistry rules;

    public JavaUpgradeService(RuleRegistry rules) {
        this.rules = rules;
    }

    /**
     * Converts the job from {@code source} to {@code target} and waits until it is done.
     *
     * @throws IllegalArgumentException when a release is not supported or both are the same;
     *                                  the job is then not started and stays NONE
     */
    public void run(UpgradeJob job, int source, int target) {
        List<UpgradeStep> steps = UpgradePlanner.plan(source, target);
        job.start(source, target);
        JavaSources sources = new JavaSources(job.afterDirectory());
        List<UpgradeNote> notes = new ArrayList<>();
        List<UpgradeNote> manualReview = new ArrayList<>();
        UpgradeStep currentStep = null;
        UpgradeRule currentRule = null;
        try {
            for (UpgradeStep step : steps) {
                currentStep = step;
                for (UpgradeRule rule : rules.forStep(step)) {
                    currentRule = rule;
                    collect(rule.apply(context(job, source, target, step, sources, rule)), notes, manualReview);
                }
            }
            currentStep = null;
            for (UpgradeRule rule : rules.conversionRules()) {
                currentRule = rule;
                collect(rule.apply(context(job, source, target, null, sources, rule)), notes, manualReview);
            }
        } catch (Exception failure) {
            manualReview.addAll(sources.problems());
            job.record(notes, manualReview);
            job.fail(failureMessage(currentStep, currentRule, failure));
            return;
        }
        manualReview.addAll(sources.problems());
        job.record(notes, manualReview);
        job.succeed();
    }

    private static UpgradeContext context(UpgradeJob job, int source, int target, UpgradeStep step,
                                          JavaSources sources, UpgradeRule rule) {
        return new UpgradeContext(job.afterDirectory(), source, target, step, sources, rule.name());
    }

    private static void collect(RuleResult result, List<UpgradeNote> notes, List<UpgradeNote> manualReview) {
        if (result != null) {
            notes.addAll(result.notes());
            manualReview.addAll(result.manualReview());
        }
    }

    /** "8→11 adımında 'JAXB bağımlılıkları' kuralı hata verdi: ..." */
    static String failureMessage(UpgradeStep step, UpgradeRule rule, Exception failure) {
        String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
        String name = rule == null ? "?" : rule.name();
        return step == null
                ? "'" + name + "' dönüşüm kuralı hata verdi: " + reason
                : step + " adımında '" + name + "' kuralı hata verdi: " + reason;
    }
}
