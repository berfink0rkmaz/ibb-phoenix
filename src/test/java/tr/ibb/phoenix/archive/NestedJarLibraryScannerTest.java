package tr.ibb.phoenix.archive;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NestedJarLibraryScannerTest {
    private final NestedJarLibraryScanner scanner = new NestedJarLibraryScanner();

    @Test
    void readsCoordinatesForLibrariesInsideSpringBootJar() throws Exception {
        List<NestedLibraryMetadata> libraries =
                scanner.scan(Path.of("fixtures/boot/fixture-boot.jar"));

        assertEquals(28, libraries.size());
        NestedLibraryMetadata slf4j = libraries.stream()
                .filter(library -> "slf4j-api".equals(library.artifactId()))
                .findFirst()
                .orElseThrow();
        assertEquals("org.slf4j", slf4j.groupId());
        assertEquals("1.7.36", slf4j.version());
        assertTrue(slf4j.pomPropertiesEntry().startsWith("META-INF/maven/"));
        assertTrue(slf4j.classPackages().contains("org.slf4j"));
        assertFalse(libraries.stream().anyMatch(library -> library.jarEntry().contains("/classes/")));
        NestedLibraryMetadata springBoot = libraries.stream()
                .filter(library -> library.jarEntry().endsWith("/spring-boot-2.7.18.jar"))
                .findFirst()
                .orElseThrow();
        assertEquals("spring-boot", springBoot.artifactId());
        assertEquals("2.7.18", springBoot.version());
    }

    @TempDir
    Path temporaryDirectory;

    @Test
    void doesNotMistakeAShadedLibraryForTheLibraryInsideIt() throws Exception {
        // kurum-util has Guava copied into it; Guava's pom.properties comes first in the JAR.
        Path fatJar = fatJarWith("BOOT-INF/lib/kurum-util-1.0.jar", "Kurum Util",
                new String[]{"com.google.guava", "guava", "31.1-jre"},
                new String[]{"tr.ibb", "kurum-util-core", "1.0"});

        NestedLibraryMetadata library = scanner.scan(fatJar).getFirst();

        assertNull(library.groupId(), "must not be reported as Guava");
        assertNull(library.pomPropertiesEntry());
        assertEquals("kurum-util", library.artifactId());
        assertEquals("1.0", library.version());
    }

    @Test
    void picksTheShadedLibrarysOwnPomPropertiesWhenTheFileNameMatches() throws Exception {
        Path fatJar = fatJarWith("BOOT-INF/lib/kurum-util-1.0.jar", "Kurum Util",
                new String[]{"com.google.guava", "guava", "31.1-jre"},
                new String[]{"tr.ibb", "kurum-util", "1.0"});

        NestedLibraryMetadata library = scanner.scan(fatJar).getFirst();

        assertEquals("tr.ibb", library.groupId());
        assertEquals("kurum-util", library.artifactId());
        assertEquals("1.0", library.version());
        assertEquals("META-INF/maven/tr.ibb/kurum-util/pom.properties", library.pomPropertiesEntry());
    }

    private Path fatJarWith(String nestedEntry, String title, String[]... poms) throws Exception {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_TITLE, title);
        ByteArrayOutputStream nestedBytes = new ByteArrayOutputStream();
        try (JarOutputStream nested = new JarOutputStream(nestedBytes, manifest)) {
            for (String[] pom : poms) {
                nested.putNextEntry(new ZipEntry(
                        "META-INF/maven/" + pom[0] + "/" + pom[1] + "/pom.properties"));
                nested.write(("groupId=" + pom[0] + "\nartifactId=" + pom[1] + "\nversion=" + pom[2] + "\n")
                        .getBytes(StandardCharsets.UTF_8));
                nested.closeEntry();
            }
        }

        Path fatJar = temporaryDirectory.resolve("app.jar");
        try (OutputStream file = Files.newOutputStream(fatJar);
             JarOutputStream outer = new JarOutputStream(file)) {
            outer.putNextEntry(new ZipEntry(nestedEntry));
            outer.write(nestedBytes.toByteArray());
            outer.closeEntry();
        }
        return fatJar;
    }
}
