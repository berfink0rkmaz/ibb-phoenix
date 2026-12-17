package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrameworkDetectorTest {
    private final JarClassAnalyzer jarClassAnalyzer =
            new JarClassAnalyzer(new ClassFileAnalyzer());
    private final FrameworkDetector frameworkDetector = new FrameworkDetector();

    @Test
    void detectsSpringFromSpringBootFixture() throws Exception {
        List<ClassFileInfo> classes =
                jarClassAnalyzer.analyze(Path.of("fixtures/boot/fixture-boot.jar"));

        List<DetectedLibrary> detected = frameworkDetector.detect(classes);

        DetectedLibrary spring = detected.stream()
                .filter(library -> library.name().equals("Spring"))
                .findFirst()
                .orElseThrow();
        assertTrue(spring.matchedPackages().stream()
                .anyMatch(packageName -> packageName.startsWith("org.springframework")));
    }

    @Test
    void recognizesCommonLibraryPackagePrefixes() {
        ClassFileInfo sample = new ClassFileInfo(
                "example.Sample",
                52,
                "Java 8",
                List.of(),
                List.of(
                        "javax.servlet",
                        "org.slf4j.impl",
                        "com.fasterxml.jackson.databind",
                        "org.springframeworkx.lookalike"));

        List<DetectedLibrary> detected = frameworkDetector.detect(List.of(sample));

        assertEquals(
                List.of("Jackson", "Java EE (javax)", "SLF4J"),
                detected.stream().map(DetectedLibrary::name).toList());
    }

    @Test
    void doesNotReportJavaSePackagesAsJavaEe() {
        ClassFileInfo desktopApp = new ClassFileInfo(
                "example.Encryptor", 52, "Java 8", List.of(),
                List.of("javax.crypto", "javax.sql", "javax.swing.table"));
        ClassFileInfo webApp = new ClassFileInfo(
                "example.Repository", 52, "Java 8", List.of(),
                List.of("javax.persistence", "javax.servletx.lookalike"));

        assertTrue(new FrameworkDetector().detect(List.of(desktopApp)).isEmpty());
        List<DetectedLibrary> detected = new FrameworkDetector().detect(List.of(webApp));
        assertEquals(1, detected.size());
        assertEquals("Java EE (javax)", detected.getFirst().name());
        assertEquals(List.of("javax.persistence"), detected.getFirst().matchedPackages());
    }
}
