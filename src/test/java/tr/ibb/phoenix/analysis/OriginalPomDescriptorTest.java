package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.archive.JarContents;
import tr.ibb.phoenix.archive.JarMetadata;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The JAR's original pom.xml as the base of the generated project (fixture-boot.jar has one). */
class OriginalPomDescriptorTest {
    private static final Path BOOT_JAR = Path.of("fixtures/boot/fixture-boot.jar");
    private static final Path SIMPLE_JAR = Path.of("fixtures/boot/fixture-simple.jar");

    @TempDir
    Path temporaryDirectory;

    @Test
    void keepsTheOriginalPomWhenItBringsEveryLibrary() throws Exception {
        List<String> libraries = nestedJars(BOOT_JAR);
        // Maven resolves every library of the JAR through the original pom, as it does for fixture-boot.
        DependencyLister maven = project -> new DependencyLister.Result(true, libraries.stream()
                .filter(name -> !name.contains("jarmode"))
                .map(OriginalPomDescriptorTest::resolved)
                .toList(), null);
        List<LibraryCatalogEntry> catalog = List.of(
                entry("org.springframework", "spring-core", "5.3.31", ArtifactPresence.FOUND, "spring-core-5.3.31.jar"),
                // No pom.properties in these JARs, so no groupId and nothing was checked in Artifactory.
                entry(null, "spring-jcl", "5.3.31", ArtifactPresence.UNKNOWN, "spring-jcl-5.3.31.jar"),
                entry(null, "tomcat-embed-core", "9.0.83", ArtifactPresence.UNKNOWN, "tomcat-embed-core-9.0.83.jar"),
                entry(null, "spring-boot-jarmode-layertools", "2.7.18", ArtifactPresence.UNKNOWN,
                        "spring-boot-jarmode-layertools-2.7.18.jar"));

        MavenProjectDescriptorGenerator.Result result = generator(maven)
                .generateWithReport(BOOT_JAR, report(catalog, 52), project());

        ProjectDescriptor descriptor = result.descriptor();
        assertEquals(ProjectDescriptor.PomSource.ORIGINAL, descriptor.pomSource());
        assertEquals("META-INF/maven/tr.ibb.phoenix.fixture/fixture-boot/pom.xml", descriptor.originalPomEntry());
        assertArrayEquals(originalPom(), Files.readAllBytes(descriptor.pomFile()),
                "nothing is missing, so pom.xml is the original file byte for byte");
        assertEquals(8, descriptor.javaRelease());
        assertEquals(List.of(), descriptor.copiedLibraries());
        assertEquals(List.of(), descriptor.pomNotes());
        try (var lib = Files.list(project().resolve("lib"))) {
            assertEquals(0, lib.count());
        }

        List<LibraryCatalogEntry> updated = result.report().libraryCatalog();
        assertEquals(3, updated.size(), "the jarmode JAR is a packaging tool, not a library");
        LibraryCatalogEntry tomcat = updated.stream()
                .filter(library -> "tomcat-embed-core".equals(library.artifactId())).findFirst().orElseThrow();
        assertEquals("org.apache.tomcat.embed", tomcat.groupId());
        assertEquals(ArtifactPresence.FOUND, tomcat.artifactPresence());
        assertTrue(updated.stream().allMatch(library -> library.artifactPresence() == ArtifactPresence.FOUND));
    }

    @Test
    void addsOnlyWhatTheOriginalPomDoesNotBring() throws Exception {
        // Maven brings spring-core only; jackson-databind is FOUND in Artifactory, spring-jcl is not.
        DependencyLister maven = project -> new DependencyLister.Result(true,
                List.of(resolved("spring-core-5.3.31.jar")), null);
        List<LibraryCatalogEntry> catalog = List.of(
                entry("org.springframework", "spring-core", "5.3.31", ArtifactPresence.FOUND, "spring-core-5.3.31.jar"),
                entry("com.fasterxml.jackson.core", "jackson-databind", "2.13.5", ArtifactPresence.FOUND,
                        "jackson-databind-2.13.5.jar"),
                entry(null, "spring-jcl", "5.3.31", ArtifactPresence.UNKNOWN, "spring-jcl-5.3.31.jar"));

        ProjectDescriptor descriptor = generator(maven)
                .generateWithReport(BOOT_JAR, report(catalog, 52), project()).descriptor();

        String pom = Files.readString(descriptor.pomFile());
        PomFile parsed = PomFile.parse(Files.readAllBytes(descriptor.pomFile()));
        assertEquals("spring-boot-starter-parent", parsed.parent().artifactId());
        assertEquals(List.of("spring-boot-starter-web", "jackson-databind", "spring-jcl-5.3.31"),
                parsed.dependencies().stream().map(PomFile.Dependency::artifactId).toList());
        assertTrue(pom.contains("<artifactId>spring-boot-maven-plugin</artifactId>"));
        assertTrue(pom.contains("<java.version>8</java.version>"));
        assertTrue(pom.contains("<systemPath>${project.basedir}/lib/spring-jcl-5.3.31.jar</systemPath>"));
        assertTrue(pom.contains("İBB-Phoenix"), "the added part is marked");
        assertEquals(List.of("lib/spring-jcl-5.3.31.jar"), descriptor.copiedLibraries());
        assertFalse(Files.exists(project().resolve("lib/jackson-databind-2.13.5.jar")));
        assertFalse(Files.exists(project().resolve("lib/spring-core-5.3.31.jar")));
    }

    @Test
    void notesAJavaLevelThatDiffersFromTheClassesButKeepsThePom() throws Exception {
        DependencyLister maven = project -> new DependencyLister.Result(true, List.of(), null);

        // fixture-boot's pom says Java 8; pretend the classes were compiled for Java 11.
        ProjectDescriptor descriptor = generator(maven)
                .generateWithReport(BOOT_JAR, report(List.of(), 55), project()).descriptor();

        assertArrayEquals(originalPom(), Files.readAllBytes(descriptor.pomFile()));
        assertEquals(8, descriptor.javaRelease());
        assertEquals(1, descriptor.pomNotes().size());
        assertTrue(descriptor.pomNotes().getFirst().reason()
                .contains("Orijinal pom Java 8 belirtiyor (maven.compiler.release) ancak sınıflar Java 11"));
    }

    @Test
    void keepsTheOriginalPomWhenMavenCannotResolveIt() throws Exception {
        DependencyLister maven = project -> DependencyLister.Result.failed(
                "Could not collect dependencies Nedeni: status code: 401");
        List<LibraryCatalogEntry> catalog = List.of(
                entry(null, "spring-jcl", "5.3.31", ArtifactPresence.UNKNOWN, "spring-jcl-5.3.31.jar"));

        MavenProjectDescriptorGenerator.Result result = generator(maven)
                .generateWithReport(BOOT_JAR, report(catalog, 52), project());

        ProjectDescriptor descriptor = result.descriptor();
        assertEquals(ProjectDescriptor.PomSource.ORIGINAL_UNCHECKED, descriptor.pomSource());
        assertArrayEquals(originalPom(), Files.readAllBytes(descriptor.pomFile()),
                "the original pom is kept even though it could not be checked");
        assertEquals(List.of(), descriptor.copiedLibraries(), "nothing is added without the check");
        assertFalse(Files.exists(project().resolve("lib/spring-jcl-5.3.31.jar")));
        String note = descriptor.pomNotes().getLast().reason();
        assertTrue(note.startsWith("Orijinal pom.xml korundu ancak dependency:list çözülemediği için"
                + " eksik bağımlılık kontrolü yapılamadı"), note);
        assertTrue(note.contains("401"), note);
        assertEquals(catalog, result.report().libraryCatalog(), "the analysis is left as it was");
    }

    @Test
    void fallsBackToTheGeneratedPomOnlyWhenTheOriginalCannotBeRead() throws Exception {
        Path jar = temporaryDirectory.resolve("broken-pom.jar");
        try (var output = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new java.util.jar.JarEntry("META-INF/maven/example/broken/pom.xml"));
            output.write("<project><unclosed>".getBytes());
            output.closeEntry();
        }
        List<Path> asked = new ArrayList<>();
        DependencyLister maven = project -> {
            asked.add(project);
            return new DependencyLister.Result(true, List.of(), null);
        };

        ProjectDescriptor descriptor = generator(maven)
                .generateWithReport(jar, report(List.of(), 52), project()).descriptor();

        assertEquals(ProjectDescriptor.PomSource.GENERATED_AFTER_ORIGINAL_FAILED, descriptor.pomSource());
        assertTrue(Files.readString(descriptor.pomFile()).contains("<artifactId>maven-compiler-plugin</artifactId>"));
        assertTrue(descriptor.pomNotes().getFirst().reason().contains("okunamadı"));
        assertEquals(List.of(), asked);
    }

    @Test
    void jarWithoutAnOriginalPomIsGeneratedAsBefore() throws Exception {
        List<Path> asked = new ArrayList<>();
        DependencyLister maven = project -> {
            asked.add(project);
            return new DependencyLister.Result(true, List.of(), null);
        };

        ProjectDescriptor descriptor = generator(maven)
                .generateWithReport(SIMPLE_JAR, report(List.of(), 52), project()).descriptor();

        assertEquals(ProjectDescriptor.PomSource.GENERATED, descriptor.pomSource());
        assertNull(descriptor.originalPomEntry());
        assertEquals(List.of(), asked, "Maven is not asked when there is no original pom");
        assertTrue(Files.readString(descriptor.pomFile()).contains("<maven.compiler.target>1.8</maven.compiler.target>"));
    }

    @Test
    void addsTheClassReleaseOnlyWhenTheOriginalPomDeclaresNoJavaLevelAndHasNoParent() throws Exception {
        String bare = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <groupId>example</groupId>
                    <artifactId>bare</artifactId>
                    <version>1</version>
                </project>
                """;

        MavenPomGenerator.OriginalPomResult written =
                new MavenPomGenerator().writeOriginal(project(), bare.getBytes(), 11);

        PomFile parsed = PomFile.parse(Files.readAllBytes(written.pomFile()));
        assertEquals("11", parsed.properties().get("maven.compiler.release"));
        assertEquals(11, written.javaRelease());
        assertEquals(1, written.notes().size());
    }

    @Test
    void readsTheJavaLevelFromThePluginConfigurationToo() throws Exception {
        String pom = """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <properties><jdk>1.8</jdk></properties>
                    <build><plugins><plugin>
                        <artifactId>maven-compiler-plugin</artifactId>
                        <configuration><target>${jdk}</target></configuration>
                    </plugin></plugins></build>
                </project>
                """;

        MavenPomGenerator.OriginalPomResult written = new MavenPomGenerator().writeOriginal(project(), pom.getBytes(), 8);

        assertEquals(8, written.javaRelease());
        assertEquals(List.of(), written.notes());
        assertEquals(pom, Files.readString(written.pomFile()));
    }

    @Test
    void readsMavenDependencyListOutput() {
        String output = """

                The following files have been resolved:
                   org.springframework:spring-web:jar:5.3.31:compile -- module spring.web
                   io.netty:netty-transport-native-epoll:jar:linux-x86_64:4.1.100.Final:runtime
                   org.junit.jupiter:junit-jupiter:jar:5.10.0:test
                """;

        List<DependencyLister.ResolvedDependency> parsed = MavenDependencyLister.parse(output);

        assertEquals(3, parsed.size());
        assertEquals("spring-web-5.3.31.jar", parsed.get(0).fileName());
        assertEquals("netty-transport-native-epoll-4.1.100.Final-linux-x86_64.jar", parsed.get(1).fileName());
        assertEquals("test", parsed.get(2).scope());
        assertEquals("Non-resolvable parent POM", MavenDependencyLister.firstError(
                "[INFO] Scanning\n[ERROR] Non-resolvable parent POM\n[ERROR] other"));
        assertEquals("Could not collect dependencies Nedeni: The following artifacts could not be resolved: 401",
                MavenDependencyLister.firstError("""
                        [ERROR] Could not collect dependencies
                        [ERROR] Failed to read artifact descriptor
                        [ERROR] \tCaused by: The following artifacts could not be resolved: 401
                        [ERROR] -> [Help 1]
                        """));
        assertEquals("Some problems were encountered while processing the POMs: Nedeni: Non-resolvable parent POM",
                MavenDependencyLister.firstError("""
                        [ERROR] [ERROR] Some problems were encountered while processing the POMs:
                        [FATAL] Non-resolvable parent POM
                        """));
    }

    private Path project() throws IOException {
        return Files.createDirectories(temporaryDirectory.resolve("project"));
    }

    private static MavenProjectDescriptorGenerator generator(DependencyLister maven) {
        return new MavenProjectDescriptorGenerator(
                new MavenPomGenerator(), new MissingLibraryExtractor(), new DeclaredVersionReader(), maven);
    }

    private static JarAnalysisReport report(List<LibraryCatalogEntry> catalog, int majorVersion) {
        return new JarAnalysisReport(
                new JarContents("fixture-boot.jar", List.of(), List.of(), List.of(), List.of(), List.of()),
                List.of(new ClassFileInfo("example.App", majorVersion, "Java " + (majorVersion - 44),
                        List.of(), List.of())),
                List.of(),
                new JarMetadata("fixture-boot.jar", "tr.ibb.phoenix.fixture", "fixture-boot", "1.0.0",
                        "META-INF/maven/tr.ibb.phoenix.fixture/fixture-boot/pom.properties", Map.of()),
                catalog);
    }

    private static LibraryCatalogEntry entry(
            String groupId, String artifactId, String version, ArtifactPresence presence, String fileName) {
        return new LibraryCatalogEntry(groupId, artifactId, version, List.of("BOOT-INF/lib/" + fileName),
                List.of(), presence, List.of(), null, "JAR manifest'i veya dosya adı");
    }

    /** What Maven prints for a JAR of fixture-boot; groupIds as in Maven Central. */
    private static DependencyLister.ResolvedDependency resolved(String fileName) {
        String base = fileName.substring(0, fileName.length() - 4);
        int separator = base.lastIndexOf('-');
        String artifactId = base.substring(0, separator);
        String version = base.substring(separator + 1);
        String groupId = artifactId.startsWith("tomcat-") ? "org.apache.tomcat.embed"
                : artifactId.startsWith("spring-boot") ? "org.springframework.boot"
                : artifactId.startsWith("spring-") ? "org.springframework"
                : "other.group";
        return new DependencyLister.ResolvedDependency(groupId, artifactId, "jar", null, version, "compile");
    }

    private static List<String> nestedJars(Path jar) throws IOException {
        try (JarFile file = new JarFile(jar.toFile())) {
            return file.stream()
                    .map(java.util.jar.JarEntry::getName)
                    .filter(name -> name.startsWith("BOOT-INF/lib/") && name.endsWith(".jar"))
                    .map(name -> name.substring("BOOT-INF/lib/".length()))
                    .toList();
        }
    }

    private static byte[] originalPom() throws IOException {
        try (JarFile file = new JarFile(BOOT_JAR.toFile())) {
            return file.getInputStream(file.getJarEntry(
                    "META-INF/maven/tr.ibb.phoenix.fixture/fixture-boot/pom.xml")).readAllBytes();
        }
    }
}
