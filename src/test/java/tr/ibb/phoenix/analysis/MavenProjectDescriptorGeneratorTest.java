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
    void writesJavaVersionAndFoundDependenciesAndCopiesEveryOtherNestedJar(@TempDir Path temporaryDirectory)
            throws Exception {
        Path outputDirectory = temporaryDirectory.resolve("project-descriptor");
        LibraryCatalogEntry found = library(
                "com.fasterxml.jackson.core", "jackson-databind", "2.13.5",
                ArtifactPresence.FOUND, "BOOT-INF/lib/jackson-databind-2.13.5.jar");
        LibraryCatalogEntry missing = library(
                "org.yaml", "snakeyaml", "1.30",
                ArtifactPresence.NOT_FOUND, "BOOT-INF/lib/snakeyaml-1.30.jar");
        // No Maven coordinate was found for spring-jcl, so its status is unknown; it must still reach lib/.
        LibraryCatalogEntry unknown = library(
                null, "spring-jcl", "5.3.31", ArtifactPresence.UNKNOWN,
                "BOOT-INF/lib/spring-jcl-5.3.31.jar");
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
        // Java 8 is written as source/target 1.8, so a real JDK 8 can compile it (javac 8 has no --release).
        assertTrue(pom.contains("<maven.compiler.source>1.8</maven.compiler.source>"));
        assertTrue(pom.contains("<maven.compiler.target>1.8</maven.compiler.target>"));
        assertFalse(pom.contains("release"), pom);
        assertFalse(JdkLocator.usesReleaseFlag(generated.pomFile()));
        assertTrue(pom.contains("<artifactId>maven-compiler-plugin</artifactId>"));
        assertTrue(pom.contains("<source>${maven.compiler.source}</source>"));
        assertTrue(pom.contains("<target>${maven.compiler.target}</target>"));
        assertTrue(pom.contains("<artifactId>jackson-databind</artifactId>"));
        assertTrue(pom.contains("<version>2.13.5</version>"));
        assertTrue(pom.contains("<scope>system</scope>"));
        assertTrue(pom.contains("<systemPath>${project.basedir}/lib/snakeyaml-1.30.jar</systemPath>"));
        assertTrue(pom.contains("<artifactId>snakeyaml-1.30</artifactId>"));
        assertEquals(List.of("lib/snakeyaml-1.30.jar", "lib/spring-jcl-5.3.31.jar"), generated.copiedLibraries());
        assertTrue(pom.contains("<systemPath>${project.basedir}/lib/spring-jcl-5.3.31.jar</systemPath>"));
        try (JarFile copied = new JarFile(outputDirectory.resolve("lib/snakeyaml-1.30.jar").toFile())) {
            assertTrue(copied.size() > 0);
        }
        assertTrue(Files.isRegularFile(outputDirectory.resolve("lib/spring-jcl-5.3.31.jar")));
        assertFalse(Files.exists(outputDirectory.resolve("lib/jackson-databind-2.13.5.jar")),
                "a library found in Artifactory comes from the repository, not from lib/");
    }

    @Test
    void keepsTheReleaseOptionForJava9AndNewer(@TempDir Path temporaryDirectory) throws Exception {
        JarAnalysisReport report = new JarAnalysisReport(
                new JarContents("modern.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(new ClassFileInfo("example.Modern", 61, "Java 17", List.of(), List.of())),
                List.of(),
                new JarMetadata("modern.jar", null, null, null, null, Map.of()),
                List.of());

        String pom = Files.readString(new MavenPomGenerator().generate(temporaryDirectory, report).pomFile());

        assertTrue(pom.contains("<maven.compiler.release>17</maven.compiler.release>"));
        assertTrue(pom.contains("<release>${maven.compiler.release}</release>"));
        assertFalse(pom.contains("maven.compiler.source"));
    }

    @Test
    void buildsJarsOlderThanJava8AsJava8(@TempDir Path temporaryDirectory) throws Exception {
        JarAnalysisReport report = new JarAnalysisReport(
                new JarContents("legacy.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(new ClassFileInfo("example.Legacy", 50, "Java 6", List.of(), List.of())),
                List.of(),
                new JarMetadata("legacy.jar", null, null, null, null, Map.of()),
                List.of());

        PomGenerationResult pom = new MavenPomGenerator().generate(temporaryDirectory, report);

        // Current JDKs cannot compile for Java 6; the build would fail before reaching any class.
        assertEquals(8, pom.javaRelease());
        assertTrue(Files.readString(pom.pomFile()).contains("<maven.compiler.target>1.8</maven.compiler.target>"));
    }

    private static LibraryCatalogEntry library(
            String groupId, String artifactId, String version,
            ArtifactPresence presence, String jarEntry) {
        return new LibraryCatalogEntry(
                groupId, artifactId, version, List.of(jarEntry), List.of(), presence, List.of(), null);
    }
}
