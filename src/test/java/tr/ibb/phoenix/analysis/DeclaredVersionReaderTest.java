package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.archive.JarMetadata;
import tr.ibb.phoenix.archive.JarMetadataReader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeclaredVersionReaderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void readsTheParentOfTheSpringBootFixture() throws Exception {
        Path jar = Path.of("fixtures/boot/fixture-boot.jar");
        JarMetadata metadata = new JarMetadataReader().read(jar);

        DeclaredVersionReader.DeclaredVersions declared = new DeclaredVersionReader().read(jar, metadata);

        assertEquals("META-INF/maven/tr.ibb.phoenix.fixture/fixture-boot/pom.xml", declared.pomEntry());
        assertEquals("org.springframework.boot:spring-boot-starter-parent:2.7.18", declared.parent().gav());
        // spring-boot-starter-web has no version in the pom: it comes from the parent, not from here.
        assertTrue(declared.pomDependencyVersions().isEmpty());
    }

    @Test
    void readsExactVersionsFromPomXmlAndClassPath() throws Exception {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH,
                "lib/slf4j-api-1.7.36.jar lib/commons-lang3-3.12.0.jar");
        Path jar = temporaryDirectory.resolve("app.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
            output.putNextEntry(new JarEntry("META-INF/maven/com.example/app/pom.xml"));
            output.write("""
                    <project>
                        <groupId>com.example</groupId><artifactId>app</artifactId><version>1.0</version>
                        <properties><jackson.version>2.13.5</jackson.version></properties>
                        <dependencies>
                            <dependency><groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-databind</artifactId><version>${jackson.version}</version></dependency>
                            <dependency><groupId>org.slf4j</groupId>
                                <artifactId>slf4j-api</artifactId><version>${from.parent}</version></dependency>
                        </dependencies>
                        <dependencyManagement><dependencies>
                            <dependency><groupId>com.example</groupId><artifactId>platform-bom</artifactId>
                                <version>2.0</version><type>pom</type><scope>import</scope></dependency>
                        </dependencies></dependencyManagement>
                    </project>
                    """.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        JarMetadata metadata = new JarMetadataReader().read(jar);

        DeclaredVersionReader.DeclaredVersions declared = new DeclaredVersionReader().read(jar, metadata);

        // ${from.parent} is defined in a parent pom that is not in the JAR, so it is not guessed.
        assertEquals(Map.of("com.fasterxml.jackson.core:jackson-databind", "2.13.5"), declared.pomDependencyVersions());
        assertEquals(List.of("com.example:platform-bom:2.0"),
                declared.importedBoms().stream().map(VersionedCoordinate::gav).toList());
        assertNull(declared.parent());
        assertEquals(Map.of("slf4j-api", "1.7.36", "commons-lang3", "3.12.0"), declared.classPathVersions());
    }

    @Test
    void dropsAClassPathLibraryListedWithTwoVersions() {
        assertEquals(Map.of("guava", "31.1-jre"), DeclaredVersionReader.classPathVersions(
                "lib/foo-1.0.jar lib/foo-2.0.jar lib/guava-31.1-jre.jar config/"));
    }

    @Test
    void splitsFileNamesWhereTheRestIsAPlainVersion() {
        assertSplit("commons-lang3-3.12.0", "commons-lang3", "3.12.0");
        assertSplit("netty-codec-http2-4.1.100.Final", "netty-codec-http2", "4.1.100.Final");
        assertSplit("my-lib-1.0.0-SNAPSHOT", "my-lib", "1.0.0-SNAPSHOT");
        assertSplit("guava-32.1.3-jre", "guava", "32.1.3-jre");
        assertSplit("log4j-1.2-api-2.17.1", "log4j-1.2-api", "2.17.1");
        assertSplit("jackson-databind-2.13.4.2", "jackson-databind", "2.13.4.2");
        assertNull(DeclaredVersionReader.splitFileName("no-version"));
    }

    @Test
    void removesAKnownClassifierButKeepsVersionQualifiers() {
        assertSplit("netty-transport-native-epoll-4.1.100.Final-linux-x86_64",
                "netty-transport-native-epoll", "4.1.100.Final");
        assertSplit("netty-tcnative-boringssl-static-2.0.61.Final-osx-aarch_64",
                "netty-tcnative-boringssl-static", "2.0.61.Final");
        assertSplit("commons-io-2.11.0-sources", "commons-io", "2.11.0");
        // "-jre" is part of guava's version, not a classifier.
        assertSplit("guava-31.1-jre", "guava", "31.1-jre");
    }

    @Test
    void doesNotUseTimestampedSnapshots() {
        // Maven keeps 1.0.0-20231201.123456-3 in the 1.0.0-SNAPSHOT folder; checking it under its
        // own name would report it as missing, so such names are not used for now.
        assertNull(DeclaredVersionReader.splitFileName("foo-1.0.0-20231201.123456-3"));
    }

    private static void assertSplit(String fileName, String artifactId, String version) {
        assertEquals(List.of(artifactId, version), List.of(DeclaredVersionReader.splitFileName(fileName)), fileName);
    }
}
