package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;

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
}
