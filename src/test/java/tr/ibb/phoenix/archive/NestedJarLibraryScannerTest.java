package tr.ibb.phoenix.archive;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
