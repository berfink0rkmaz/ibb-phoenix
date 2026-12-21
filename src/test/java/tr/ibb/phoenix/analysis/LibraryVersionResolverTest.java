package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.archive.JarMetadata;
import tr.ibb.phoenix.archive.JarMetadataReader;
import tr.ibb.phoenix.archive.NestedJarLibraryScanner;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LibraryVersionResolverTest {
    private static final URI REPOSITORY = URI.create("http://artifactory.test/repo/");

    @TempDir
    Path temporaryDirectory;

    @Test
    void completesVersionsFromTheParentPomOfTheSpringBootFixture() throws Exception {
        Path jar = Path.of("fixtures/boot/fixture-boot.jar");
        LibraryVersionResolver resolver = resolver(BomCatalogTest.springBootRepository(), 200);

        List<LibraryCatalogEntry> result = resolver.complete(jar, new JarMetadataReader().read(jar),
                List.of(packageMatch("org.slf4j", "slf4j-api")));

        LibraryCatalogEntry slf4j = result.getFirst();
        assertEquals("1.7.36", slf4j.version());
        assertEquals(ArtifactPresence.FOUND, slf4j.artifactPresence());
        assertEquals("uygulamanın parent pom'u org.springframework.boot:spring-boot-starter-parent:2.7.18",
                slf4j.versionSource());
        assertEquals(List.of("http://artifactory.test/repo/org/slf4j/slf4j-api/1.7.36/slf4j-api-1.7.36.jar"),
                slf4j.checkedUrls());
    }

    @Test
    void prefersTheExactClassPathVersionAndNeedsNoBom() throws Exception {
        Path jar = jarWithClassPath("lib/commons-lang3-3.12.0.jar");
        BomCatalogTest.FakeRepository repository = new BomCatalogTest.FakeRepository();

        List<LibraryCatalogEntry> result = resolver(repository, 200).complete(jar, new JarMetadataReader().read(jar),
                List.of(packageMatch("org.apache.commons", "commons-lang3")));

        assertEquals("3.12.0", result.getFirst().version());
        assertEquals(LibraryVersionResolver.SOURCE_CLASS_PATH, result.getFirst().versionSource());
        assertTrue(repository.requests.isEmpty(), "no BOM is downloaded when an exact version exists");
    }

    @Test
    void usesTheBomOfAnExactLibraryVersionOnlyIfTheBomListsThatVersion() throws Exception {
        Path jar = jarWithClassPath(null);
        BomCatalogTest.FakeRepository repository = new BomCatalogTest.FakeRepository()
                .pom("org.springframework:spring-framework-bom:5.3.31", """
                        <project><dependencyManagement><dependencies>
                            <dependency><groupId>org.springframework</groupId><artifactId>spring-core</artifactId>
                                <version>5.3.31</version></dependency>
                            <dependency><groupId>org.springframework</groupId><artifactId>spring-web</artifactId>
                                <version>5.3.31</version></dependency>
                        </dependencies></dependencyManagement></project>""");
        LibraryCatalogEntry springCore = new LibraryCatalogEntry("org.springframework", "spring-core", "5.3.31",
                List.of("BOOT-INF/lib/spring-core-5.3.31.jar"), List.of(), ArtifactPresence.FOUND, List.of(), null,
                LibraryVersionResolver.SOURCE_NESTED_JAR);

        List<LibraryCatalogEntry> result = resolver(repository, 200).complete(jar, new JarMetadataReader().read(jar),
                List.of(springCore, packageMatch("org.springframework", "spring-web")));

        assertEquals(springCore, result.getFirst(), "entries that already have a version are not touched");
        assertEquals("5.3.31", result.get(1).version());
        assertTrue(result.get(1).versionSource().startsWith("BOM org.springframework:spring-framework-bom:5.3.31"));
    }

    @Test
    void leavesTheVersionEmptyWhenBomsDisagree() throws Exception {
        Path jar = jarWithClassPath(null);
        BomCatalogTest.FakeRepository repository = new BomCatalogTest.FakeRepository()
                .pom("org.springframework:spring-framework-bom:5.3.31", """
                        <project><dependencyManagement><dependencies>
                            <dependency><groupId>org.springframework</groupId><artifactId>spring-core</artifactId>
                                <version>5.3.31</version></dependency>
                            <dependency><groupId>org.slf4j</groupId><artifactId>slf4j-api</artifactId>
                                <version>1.7.30</version></dependency>
                        </dependencies></dependencyManagement></project>""")
                .pom("com.fasterxml.jackson:jackson-bom:2.13.5", """
                        <project><dependencyManagement><dependencies>
                            <dependency><groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-databind</artifactId><version>2.13.5</version></dependency>
                            <dependency><groupId>org.slf4j</groupId><artifactId>slf4j-api</artifactId>
                                <version>1.7.36</version></dependency>
                        </dependencies></dependencyManagement></project>""");

        List<LibraryCatalogEntry> result = resolver(repository, 200).complete(jar, new JarMetadataReader().read(jar),
                List.of(nested("org.springframework", "spring-core", "5.3.31"),
                        nested("com.fasterxml.jackson.core", "jackson-databind", "2.13.5"),
                        packageMatch("org.slf4j", "slf4j-api")));

        LibraryCatalogEntry slf4j = result.get(2);
        assertNull(slf4j.version());
        assertEquals(ArtifactPresence.UNKNOWN, slf4j.artifactPresence());
        assertTrue(slf4j.detail().contains("BOM'lar farklı sürümler veriyor"), slf4j.detail());
    }

    @Test
    void explainsWhyNoVersionWasFound() throws Exception {
        Path jar = jarWithClassPath(null);

        List<LibraryCatalogEntry> result = resolver(new BomCatalogTest.FakeRepository(), 200)
                .complete(jar, new JarMetadataReader().read(jar), List.of(packageMatch("org.slf4j", "slf4j-api")));

        assertNull(result.getFirst().version());
        assertTrue(result.getFirst().detail().contains("BOM seçmek için kesin bir sürüm de yok"), result.getFirst().detail());
    }

    @Test
    void touchesNothingWhenEveryLibraryAlreadyHasAVersion() throws Exception {
        LibraryVersionResolver resolver = new LibraryVersionResolver(new DeclaredVersionReader(),
                new BomCatalog(REPOSITORY, uri -> {
                    throw new AssertionError("no download expected");
                }), verifier(500));
        List<LibraryCatalogEntry> catalog = List.of(nested("org.springframework", "spring-core", "5.3.31"));

        // The JAR does not even need to exist, because nothing has to be read.
        assertEquals(catalog, resolver.complete(temporaryDirectory.resolve("missing.jar"), null, catalog));
    }

    private static LibraryVersionResolver resolver(BomCatalogTest.FakeRepository repository, int headStatus) {
        return new LibraryVersionResolver(new DeclaredVersionReader(), new BomCatalog(REPOSITORY, repository),
                verifier(headStatus));
    }

    private static MavenArtifactRepositoryVerifier verifier(int headStatus) {
        return new MavenArtifactRepositoryVerifier(REPOSITORY, new KnownLibraryCoordinateMapper(),
                new NestedJarLibraryScanner(), request -> headStatus);
    }

    private static LibraryCatalogEntry packageMatch(String groupId, String artifactId) {
        return new LibraryCatalogEntry(groupId, artifactId, null, List.of(), List.of(groupId),
                ArtifactPresence.UNKNOWN, List.of(), "Paket eşleşti ancak Maven sürümü bulunamadı");
    }

    private static LibraryCatalogEntry nested(String groupId, String artifactId, String version) {
        return new LibraryCatalogEntry(groupId, artifactId, version,
                List.of("BOOT-INF/lib/" + artifactId + "-" + version + ".jar"), List.of(), ArtifactPresence.FOUND,
                List.of(), null, LibraryVersionResolver.SOURCE_NESTED_JAR);
    }

    private Path jarWithClassPath(String classPath) throws Exception {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (classPath != null) {
            manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, classPath);
        }
        Path jar = Files.createTempFile(temporaryDirectory, "app", ".jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
            output.putNextEntry(new JarEntry("com/app/Main.class"));
            output.write(new byte[] {0});
            output.closeEntry();
        }
        return jar;
    }
}
