package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.archive.JarContents;
import tr.ibb.phoenix.archive.JarMetadata;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenProjectDescriptorGeneratorTest {
    @Test
    void writesJavaVersionAndFoundDependenciesAndCopiesMissingJars(@TempDir Path temporaryDirectory)
            throws Exception {
        Path outputDirectory = temporaryDirectory.resolve("project-descriptor");
        LibraryCatalogEntry found = library(
                "com.fasterxml.jackson.core", "jackson-databind", "2.13.5",
                ArtifactPresence.FOUND, "BOOT-INF/lib/jackson-databind-2.13.5.jar");
        LibraryCatalogEntry missing = library(
                "org.yaml", "snakeyaml", "1.30",
                ArtifactPresence.NOT_FOUND, "BOOT-INF/lib/snakeyaml-1.30.jar");
        LibraryCatalogEntry unknown = library(
                null, "custom-lib", "1.0", ArtifactPresence.UNKNOWN,
                "BOOT-INF/lib/custom-lib-1.0.jar");
        JarAnalysisReport report = new JarAnalysisReport(
                new JarContents("fixture-boot.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(new ClassFileInfo("example.App", 52, "Java 8", List.of(), List.of())),
                List.of(),
                new JarMetadata("fixture-boot.jar", "tr.ibb.phoenix.fixture", "fixture-boot",
                        "1.0.0", null, Map.of()),
                List.of(found, missing, unknown));

        ProjectDescriptor generated = new MavenProjectDescriptorGenerator(
                new MavenPomGenerator(), new MissingLibraryExtractor())
                .generate(Path.of("fixtures/boot/fixture-boot.jar"), report, outputDirectory);

        String pom = Files.readString(generated.pomFile());
        assertEquals(8, generated.javaRelease());
        assertEquals(List.of("com.fasterxml.jackson.core:jackson-databind"),
                generated.declaredDependencies());
        assertTrue(pom.contains("<maven.compiler.release>8</maven.compiler.release>"));
        assertTrue(pom.contains("<artifactId>maven-compiler-plugin</artifactId>"));
        assertTrue(pom.contains("<release>${maven.compiler.release}</release>"));
        assertTrue(pom.contains("<artifactId>jackson-databind</artifactId>"));
        assertTrue(pom.contains("<version>2.13.5</version>"));
        assertTrue(pom.contains("<scope>system</scope>"));
        assertTrue(pom.contains("<systemPath>${project.basedir}/lib/snakeyaml-1.30.jar</systemPath>"));
        assertTrue(pom.contains("<artifactId>snakeyaml-1.30</artifactId>"));
        assertEquals(List.of("lib/snakeyaml-1.30.jar"), generated.copiedLibraries());
        try (JarFile copied = new JarFile(outputDirectory.resolve("lib/snakeyaml-1.30.jar").toFile())) {
            assertTrue(copied.size() > 0);
        }
        assertFalse(Files.exists(outputDirectory.resolve("lib/custom-lib-1.0.jar")));
    }

    private static LibraryCatalogEntry library(
            String groupId, String artifactId, String version,
            ArtifactPresence presence, String jarEntry) {
        return new LibraryCatalogEntry(
                groupId, artifactId, version, List.of(jarEntry), List.of(), presence, List.of(), null);
    }
}
