package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BomCatalogTest {
    private static final String REPOSITORY = "http://artifactory.test/repo/";

    /** Serves poms by "groupId:artifactId:version"; anything else is a 404. */
    static final class FakeRepository implements BomCatalog.PomDownloader {
        final Map<String, String> poms = new HashMap<>();
        final List<URI> requests = new ArrayList<>();

        FakeRepository pom(String gav, String xml) {
            String[] parts = gav.split(":");
            poms.put(REPOSITORY + parts[0].replace('.', '/') + "/" + parts[1] + "/" + parts[2] + "/"
                    + parts[1] + "-" + parts[2] + ".pom", xml);
            return this;
        }

        @Override
        public Optional<byte[]> download(URI uri) {
            requests.add(uri);
            String xml = poms.get(uri.toString());
            return xml == null ? Optional.empty() : Optional.of(xml.getBytes(StandardCharsets.UTF_8));
        }
    }

    static FakeRepository springBootRepository() {
        return new FakeRepository()
                .pom("org.springframework.boot:spring-boot-starter-parent:2.7.18", """
                        <project><parent><groupId>org.springframework.boot</groupId>
                            <artifactId>spring-boot-dependencies</artifactId><version>2.7.18</version></parent>
                            <artifactId>spring-boot-starter-parent</artifactId></project>""")
                .pom("org.springframework.boot:spring-boot-dependencies:2.7.18", """
                        <project><groupId>org.springframework.boot</groupId>
                            <artifactId>spring-boot-dependencies</artifactId><version>2.7.18</version>
                            <properties><slf4j.version>1.7.36</slf4j.version>
                                <tomcat.version>9.0.83</tomcat.version><jackson-bom.version>2.13.5</jackson-bom.version>
                            </properties>
                            <dependencyManagement><dependencies>
                                <dependency><groupId>org.slf4j</groupId><artifactId>slf4j-api</artifactId>
                                    <version>${slf4j.version}</version></dependency>
                                <dependency><groupId>org.apache.tomcat.embed</groupId>
                                    <artifactId>tomcat-embed-core</artifactId><version>${tomcat.version}</version></dependency>
                                <dependency><groupId>com.fasterxml.jackson</groupId><artifactId>jackson-bom</artifactId>
                                    <version>${jackson-bom.version}</version><type>pom</type><scope>import</scope></dependency>
                            </dependencies></dependencyManagement></project>""")
                .pom("com.fasterxml.jackson:jackson-bom:2.13.5", """
                        <project><parent><groupId>com.fasterxml.jackson</groupId>
                            <artifactId>jackson-parent</artifactId><version>2.13</version></parent>
                            <artifactId>jackson-bom</artifactId><version>2.13.5</version>
                            <dependencyManagement><dependencies>
                                <dependency><groupId>com.fasterxml.jackson.core</groupId>
                                    <artifactId>jackson-databind</artifactId><version>${jackson.version}</version></dependency>
                                <dependency><groupId>org.slf4j</groupId><artifactId>slf4j-api</artifactId>
                                    <version>1.7.0</version></dependency>
                            </dependencies></dependencyManagement></project>""")
                .pom("com.fasterxml.jackson:jackson-parent:2.13", """
                        <project><artifactId>jackson-parent</artifactId><version>2.13</version>
                            <properties><jackson.version>2.13.5</jackson.version></properties>
                            <dependencyManagement><dependencies>
                                <dependency><groupId>junit</groupId><artifactId>junit</artifactId>
                                    <version>4.13.2</version></dependency>
                            </dependencies></dependencyManagement></project>""");
    }

    @Test
    void readsTheParentChainImportsAndPropertiesLikeMaven() {
        FakeRepository repository = springBootRepository();
        BomCatalog catalog = new BomCatalog(URI.create(REPOSITORY), repository);

        BomCatalog.ManagedVersions managed = catalog.load(List.of(new BomCatalog.Anchor(
                new VersionedCoordinate("org.springframework.boot", "spring-boot-starter-parent", "2.7.18"),
                true, "parent")));

        assertEquals(Map.of("9.0.83", "parent"), managed.versions().get("org.apache.tomcat.embed:tomcat-embed-core"));
        // The property comes from jackson-bom's own parent.
        assertEquals(Map.of("2.13.5", "parent"), managed.versions().get("com.fasterxml.jackson.core:jackson-databind"));
        // The importing BOM's own entry wins over the imported BOM's entry.
        assertEquals(Map.of("1.7.36", "parent"), managed.versions().get("org.slf4j:slf4j-api"));
        // An imported BOM's parent manages nothing for us: Maven does not inherit it either.
        assertEquals(null, managed.versions().get("junit:junit"));
        assertTrue(managed.failures().isEmpty(), managed.failures().toString());
    }

    @Test
    void downloadsEachPomOnlyOnce() {
        FakeRepository repository = springBootRepository();
        BomCatalog catalog = new BomCatalog(URI.create(REPOSITORY), repository);

        catalog.load(List.of(new BomCatalog.Anchor(
                new VersionedCoordinate("org.springframework.boot", "spring-boot-starter-parent", "2.7.18"),
                true, "parent")));

        assertEquals((long) repository.requests.size(), repository.requests.stream().distinct().count());
    }

    @Test
    void reportsAMissingBomInsteadOfFailing() {
        BomCatalog catalog = new BomCatalog(URI.create(REPOSITORY), new FakeRepository());

        BomCatalog.ManagedVersions managed = catalog.load(List.of(new BomCatalog.Anchor(
                new VersionedCoordinate("com.example", "missing-bom", "1.0"), false, "missing")));

        assertTrue(managed.versions().isEmpty());
        assertEquals(List.of("com.example:missing-bom:1.0: depoda yok (404)"), managed.failures());
    }

    @Test
    void reportsANetworkErrorInsteadOfFailing() {
        BomCatalog catalog = new BomCatalog(URI.create(REPOSITORY), uri -> {
            throw new IOException("Connection refused");
        });

        BomCatalog.ManagedVersions managed = catalog.load(List.of(new BomCatalog.Anchor(
                new VersionedCoordinate("com.example", "bom", "1.0"), false, "bom")));

        assertTrue(managed.versions().isEmpty());
        assertTrue(managed.failures().getFirst().contains("Connection refused"));
    }

    @Test
    void stopsAtImportCycles() {
        FakeRepository repository = new FakeRepository()
                .pom("com.example:a:1", """
                        <project><dependencyManagement><dependencies>
                            <dependency><groupId>com.example</groupId><artifactId>b</artifactId><version>1</version>
                                <type>pom</type><scope>import</scope></dependency>
                            <dependency><groupId>com.example</groupId><artifactId>lib-a</artifactId>
                                <version>1.0</version></dependency>
                        </dependencies></dependencyManagement></project>""")
                .pom("com.example:b:1", """
                        <project><dependencyManagement><dependencies>
                            <dependency><groupId>com.example</groupId><artifactId>a</artifactId><version>1</version>
                                <type>pom</type><scope>import</scope></dependency>
                            <dependency><groupId>com.example</groupId><artifactId>lib-b</artifactId>
                                <version>2.0</version></dependency>
                        </dependencies></dependencyManagement></project>""");

        BomCatalog.ManagedVersions managed = new BomCatalog(URI.create(REPOSITORY), repository).load(List.of(
                new BomCatalog.Anchor(new VersionedCoordinate("com.example", "a", "1"), false, "a")));

        assertEquals(Map.of("1.0", "a"), managed.versions().get("com.example:lib-a"));
        assertEquals(Map.of("2.0", "a"), managed.versions().get("com.example:lib-b"));
    }

    @Test
    void ignoresABomThatDoesNotListTheLibraryItWasChosenFor() {
        FakeRepository repository = new FakeRepository().pom("org.springframework:spring-framework-bom:5.3.31", """
                <project><dependencyManagement><dependencies>
                    <dependency><groupId>org.springframework</groupId><artifactId>spring-core</artifactId>
                        <version>5.3.30</version></dependency>
                    <dependency><groupId>org.springframework</groupId><artifactId>spring-web</artifactId>
                        <version>5.3.30</version></dependency>
                </dependencies></dependencyManagement></project>""");

        BomCatalog.ManagedVersions managed = new BomCatalog(URI.create(REPOSITORY), repository).load(List.of(
                new BomCatalog.Anchor(new VersionedCoordinate("org.springframework", "spring-framework-bom", "5.3.31"),
                        false, "bom", new VersionedCoordinate("org.springframework", "spring-core", "5.3.31"))));

        assertTrue(managed.versions().isEmpty());
        assertTrue(managed.failures().getFirst().contains("spring-core:5.3.31 sürümünü listelemiyor"));
    }
}
