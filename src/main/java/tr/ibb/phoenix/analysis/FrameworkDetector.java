package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Recognizes libraries from package names referenced by analyzed classes.
 */
@Component
public class FrameworkDetector {
    private static final Map<String, String> PACKAGE_PREFIXES = Map.ofEntries(
            Map.entry("org.springframework", "Spring"),
            Map.entry("javax", "Java EE (javax)"),
            Map.entry("jakarta", "Jakarta EE"),
            Map.entry("org.slf4j", "SLF4J"),
            Map.entry("ch.qos.logback", "Logback"),
            Map.entry("org.apache.logging.log4j", "Log4j"),
            Map.entry("com.fasterxml.jackson", "Jackson"),
            Map.entry("org.hibernate", "Hibernate"),
            Map.entry("org.junit", "JUnit"),
            Map.entry("org.mockito", "Mockito"),
            Map.entry("com.google.common", "Guava"),
            Map.entry("io.netty", "Netty"),
            Map.entry("org.apache.commons", "Apache Commons"),
            Map.entry("org.apache.kafka", "Apache Kafka"));

    /** Matches referenced packages against the built-in library prefixes. */
    public List<DetectedLibrary> detect(Collection<ClassFileInfo> classFiles) {
        Objects.requireNonNull(classFiles, "classFiles must not be null");

        SortedMap<String, SortedSet<String>> detected = new TreeMap<>();
        for (ClassFileInfo classFile : classFiles) {
            for (String packageName : classFile.externalPackages()) {
                for (Map.Entry<String, String> rule : PACKAGE_PREFIXES.entrySet()) {
                    if (matchesPrefix(packageName, rule.getKey())) {
                        detected.computeIfAbsent(rule.getValue(), ignored -> new TreeSet<>())
                                .add(packageName);
                    }
                }
            }
        }

        return detected.entrySet().stream()
                .map(entry -> new DetectedLibrary(
                        entry.getKey(),
                        List.copyOf(entry.getValue())))
                .toList();
    }

    private static boolean matchesPrefix(String packageName, String prefix) {
        // Respect package boundaries so "org.foo" does not match "org.foobar".
        return packageName.equals(prefix) || packageName.startsWith(prefix + ".");
    }
}
