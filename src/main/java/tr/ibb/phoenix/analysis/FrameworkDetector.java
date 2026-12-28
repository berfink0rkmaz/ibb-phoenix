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
 * Recognizes libraries from package names referenced by analyzed classes and from the
 * library list (BOOT-INF/lib JARs and the JAR's own pom.xml). The same prefixes are matched
 * against package names and groupIds.
 */
@Component
public class FrameworkDetector {
    /** Prefixes of package names, also used for groupIds (they are mostly the same). */
    private static final Map<String, String> PACKAGE_PREFIXES = Map.ofEntries(
            Map.entry("org.springframework", "Spring"),
            // Only Java EE packages: javax.crypto, javax.sql, javax.swing etc. belong to Java SE.
            Map.entry("javax.servlet", "Java EE (javax)"),
            Map.entry("javax.persistence", "Java EE (javax)"),
            Map.entry("javax.validation", "Java EE (javax)"),
            Map.entry("javax.ejb", "Java EE (javax)"),
            Map.entry("javax.jms", "Java EE (javax)"),
            Map.entry("javax.ws.rs", "Java EE (javax)"),
            Map.entry("javax.faces", "Java EE (javax)"),
            Map.entry("javax.enterprise", "Java EE (javax)"),
            Map.entry("javax.inject", "Java EE (javax)"),
            Map.entry("javax.mail", "Java EE (javax)"),
            Map.entry("javax.websocket", "Java EE (javax)"),
            Map.entry("javax.json", "Java EE (javax)"),
            Map.entry("javax.batch", "Java EE (javax)"),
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
            Map.entry("org.apache.kafka", "Apache Kafka"),
            Map.entry("org.springframework.boot", "Spring Boot"),
            Map.entry("org.springframework.web.servlet", "Spring MVC"),
            Map.entry("org.benf", "CFR"),
            Map.entry("org.jetbrains.java.decompiler", "Vineflower"),
            Map.entry("org.objectweb.asm", "ASM"),
            Map.entry("org.thymeleaf", "Thymeleaf"),
            Map.entry("org.apache.catalina", "Tomcat"),
            Map.entry("org.apache.tomcat", "Tomcat"));

    /**
     * Only for libraries whose groupId differs from their package names, or whose family is
     * known only from the artifactId. A null artifactId prefix matches every artifactId.
     */
    private static final List<CoordinateRule> COORDINATE_RULES = List.of(
            new CoordinateRule("org.ow2.asm", null, "ASM"),
            new CoordinateRule("org.vineflower", null, "Vineflower"),
            new CoordinateRule("com.google.guava", null, "Guava"),
            new CoordinateRule("commons-", null, "Apache Commons"),
            new CoordinateRule("org.springframework.boot", "spring-boot-starter-web", "Spring MVC"),
            new CoordinateRule("org.springframework", "spring-webmvc", "Spring MVC"));

    private record CoordinateRule(String groupIdPrefix, String artifactIdPrefix, String name) {
        boolean matches(String groupId, String artifactId) {
            boolean group = groupIdPrefix.endsWith("-")
                    ? groupId.startsWith(groupIdPrefix)
                    : matchesPrefix(groupId, groupIdPrefix);
            return group && (artifactIdPrefix == null
                    || (artifactId != null && artifactId.startsWith(artifactIdPrefix)));
        }
    }

    /** Matches referenced packages against the built-in library prefixes. */
    public List<DetectedLibrary> detect(Collection<ClassFileInfo> classFiles) {
        return detect(classFiles, List.of());
    }

    /**
     * Matches referenced packages and the library list. For a library the matched value is
     * its "groupId:artifactId".
     */
    public List<DetectedLibrary> detect(Collection<ClassFileInfo> classFiles,
                                        Collection<LibraryCatalogEntry> libraries) {
        Objects.requireNonNull(classFiles, "classFiles must not be null");
        Objects.requireNonNull(libraries, "libraries must not be null");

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
        for (LibraryCatalogEntry library : libraries) {
            if (library.groupId() == null || library.groupId().isBlank()) {
                continue;
            }
            String coordinate = library.groupId() + ":" + library.artifactId();
            for (Map.Entry<String, String> rule : PACKAGE_PREFIXES.entrySet()) {
                if (matchesPrefix(library.groupId(), rule.getKey())) {
                    detected.computeIfAbsent(rule.getValue(), ignored -> new TreeSet<>()).add(coordinate);
                }
            }
            for (CoordinateRule rule : COORDINATE_RULES) {
                if (rule.matches(library.groupId(), library.artifactId())) {
                    detected.computeIfAbsent(rule.name(), ignored -> new TreeSet<>()).add(coordinate);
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
