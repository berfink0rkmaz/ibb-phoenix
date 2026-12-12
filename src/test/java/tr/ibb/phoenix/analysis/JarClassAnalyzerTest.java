package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarClassAnalyzerTest {
    private final JarClassAnalyzer jarClassAnalyzer =
            new JarClassAnalyzer(new ClassFileAnalyzer());

    @Test
    void readsJavaVersionNamesAndExternalPackagesFromSimpleJar() throws Exception {
        List<ClassFileInfo> classes =
                jarClassAnalyzer.analyze(Path.of("fixtures/simple/simple.jar"));

        assertEquals(6, classes.size());
        assertTrue(classes.stream().allMatch(info ->
                info.classFileMajorVersion() == 52
                        && info.javaVersion().equals("Java 8")));

        ClassFileInfo person = classes.stream()
                .filter(info -> info.className().equals(
                        "tr.ibb.phoenix.fixture.simple.Person"))
                .findFirst()
                .orElseThrow();
        assertTrue(person.externalPackages().contains("java.io"));
        assertTrue(person.externalPackages().contains("java.lang"));
    }

    @Test
    void readsRuntimeAnnotations() throws Exception {
        String resourceName = "/" + AnnotatedSample.class.getName().replace('.', '/') + ".class";
        byte[] classBytes;
        try (var input = AnnotatedSample.class.getResourceAsStream(resourceName)) {
            if (input == null) {
                throw new AssertionError("Could not load test class bytes");
            }
            classBytes = input.readAllBytes();
        }

        ClassFileInfo info = new ClassFileAnalyzer().analyze(classBytes);

        assertTrue(info.annotations().contains("java.lang.Deprecated"));
    }

    @Deprecated
    private static final class AnnotatedSample {
        @Deprecated
        private String oldMethod() {
            return "legacy";
        }
    }
}
