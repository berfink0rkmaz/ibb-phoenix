package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnownLibraryCoordinateMapperTest {
    private final KnownLibraryCoordinateMapper mapper = new KnownLibraryCoordinateMapper();

    @Test
    void containsAtLeastTenKnownPackageMappings() {
        assertTrue(mapper.mappingCount() >= 10);
        assertEquals("org.springframework:spring-context",
                mapper.findByPackageName("org.springframework.context.annotation")
                        .orElseThrow().gav());
        assertEquals("com.fasterxml.jackson.core:jackson-databind",
                mapper.findByPackageName("com.fasterxml.jackson.databind.ser")
                        .orElseThrow().gav());
        assertEquals("org.slf4j:slf4j-api",
                mapper.findByPackageName("org.slf4j.helpers").orElseThrow().gav());
        assertEquals("org.yaml:snakeyaml",
                mapper.findByPackageName("org.yaml.snakeyaml.constructor").orElseThrow().gav());
    }

    @Test
    void prefersMostSpecificPrefixAndRequiresPackageBoundary() {
        assertEquals("org.springframework:spring-webmvc",
                mapper.findByPackageName("org.springframework.web.servlet")
                        .orElseThrow().gav());
        assertTrue(mapper.findByPackageName("org.springframework.webfoo").isEmpty());
        assertTrue(mapper.findByPackageName(" ").isEmpty());
    }

    @Test
    void returnsIndependentPackageToCoordinateMatches() {
        List<PackageLibraryMatch> matches = mapper.mapPackages(List.of(
                "org.slf4j.helpers",
                "org.springframework.context.annotation",
                "org.slf4j.helpers",
                "com.example.unknown"));

        assertEquals(2, matches.size());
        assertEquals("org.slf4j.helpers", matches.get(0).packageName());
        assertEquals("org.slf4j:slf4j-api", matches.get(0).gav());
        assertEquals("org.springframework.context.annotation", matches.get(1).packageName());
        assertEquals("org.springframework:spring-context", matches.get(1).gav());
    }
}
