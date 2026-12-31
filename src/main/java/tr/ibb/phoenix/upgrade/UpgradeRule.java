package tr.ibb.phoenix.upgrade;

import java.io.IOException;

/**
 * One migration rule. Whether it is a step rule (runs only in its own step, such as adding JAXB
 * in 8→11) or a conversion rule (runs once for the whole conversion, such as writing the target
 * release to pom.xml) is decided by the list it is put in, see {@link RuleRegistry}; a rule does
 * not need to check that itself.
 */
public interface UpgradeRule {
    /** Shown in notes and error messages, e.g. "JAXB bağımlılıkları". */
    String name();

    /** Works on {@link UpgradeContext#projectDirectory()} (the {@code after/} copy). */
    RuleResult apply(UpgradeContext context) throws IOException;
}
