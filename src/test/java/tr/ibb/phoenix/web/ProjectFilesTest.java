package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectFilesTest {
    private final Path root = Path.of("/tmp/phoenix-job/output/app");

    @Test
    void resolvesFilesInsideTheProject() {
        assertEquals(root.resolve("src/main/java/A.java"),
                ProjectFiles.resolveInside(root, "src/main/java/A.java").orElseThrow());
        assertEquals(root.resolve("pom.xml"), ProjectFiles.resolveInside(root, "src/../pom.xml").orElseThrow());
    }

    @Test
    void refusesPathsThatLeaveTheProject() {
        assertTrue(ProjectFiles.resolveInside(root, "../other/pom.xml").isEmpty());
        assertTrue(ProjectFiles.resolveInside(root, "../app-secret/x").isEmpty(), "a sibling with the same prefix is outside");
        assertTrue(ProjectFiles.resolveInside(root, "/etc/passwd").isEmpty());
        assertTrue(ProjectFiles.resolveInside(root, ".").isEmpty());
        assertTrue(ProjectFiles.resolveInside(root, "").isEmpty());
        assertTrue(ProjectFiles.resolveInside(null, "pom.xml").isEmpty());
    }
}
