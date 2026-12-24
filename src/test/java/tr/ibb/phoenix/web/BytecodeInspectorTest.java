package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import tr.ibb.phoenix.analysis.ArtifactPresence;
import tr.ibb.phoenix.analysis.ClassFileInfo;
import tr.ibb.phoenix.analysis.JarAnalysisReport;
import tr.ibb.phoenix.analysis.LibraryCatalogEntry;
import tr.ibb.phoenix.analysis.PackageLibraryMatch;
import tr.ibb.phoenix.analysis.UnreadableClass;
import tr.ibb.phoenix.archive.ApplicationClassEntry;
import tr.ibb.phoenix.archive.JarContents;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BytecodeInspectorTest {

    @Test
    void describesEveryClassAndLinksPackagesToLibraries() {
        JarContents contents = new JarContents("app.jar", List.of(), List.of(), List.of(), List.of(
                new ApplicationClassEntry("BOOT-INF/classes/com/acme/web/HomeController.class", "com/acme/web/HomeController.class"),
                new ApplicationClassEntry("BOOT-INF/classes/com/acme/web/HomeController$1.class", "com/acme/web/HomeController$1.class"),
                new ApplicationClassEntry("BOOT-INF/classes/com/acme/App.class", "com/acme/App.class")), List.of());
        List<ClassFileInfo> classes = List.of(
                new ClassFileInfo("com.acme.web.HomeController", 61, "Java 17",
                        List.of("org.springframework.web.bind.annotation.RestController"),
                        List.of("org.springframework.web.bind.annotation", "com.google.common.collect")),
                new ClassFileInfo("com.acme.web.HomeController$1", 61, "Java 17", List.of(),
                        List.of("org.springframework.web.bind.annotation")),
                new ClassFileInfo("com.acme.App", 61, "Java 17",
                        List.of("org.springframework.boot.autoconfigure.SpringBootApplication"),
                        List.of("org.springframework.boot.autoconfigure")));
        List<LibraryCatalogEntry> catalog = List.of(new LibraryCatalogEntry(
                "org.springframework", "spring-web", "6.2.1", List.of("BOOT-INF/lib/spring-web-6.2.1.jar"),
                List.of("org.springframework.web.bind.annotation"), ArtifactPresence.FOUND, List.of(), null, "pom.properties"));
        List<PackageLibraryMatch> matches = List.of(
                new PackageLibraryMatch("org.springframework.boot", "org.springframework.boot", "spring-boot"));
        JarAnalysisReport report = new JarAnalysisReport(contents, classes, List.of(), null, catalog, matches, List.of(),
                List.of(new UnreadableClass("com.acme.Broken", "BOOT-INF/classes/com/acme/Broken.class", "bad magic")));

        BytecodeInspector inspector = BytecodeInspector.of(report);

        assertEquals(List.of("com.acme.App", "com.acme.web.HomeController", "com.acme.web.HomeController$1"),
                inspector.classes().stream().map(BytecodeInspector.ClassRow::className).toList());
        BytecodeInspector.ClassRow controller = inspector.classes().get(1);
        assertEquals("BOOT-INF/classes/com/acme/web/HomeController.class", controller.jarEntry());
        assertEquals("src/main/java/com/acme/web/HomeController.java", controller.sourceFile());
        assertEquals("org.springframework:spring-web", controller.libraries().get(0).library(),
                "an exact package of a nested JAR");
        assertNull(controller.libraries().get(1).library(), "guava is not in the catalog");
        assertEquals("org.springframework.boot:spring-boot", inspector.classes().get(0).libraries().get(0).library(),
                "a package match covers its sub-packages");
        assertFalse(inspector.classes().get(2).topLevel());
        assertEquals(1, inspector.unreadable().size());

        BytecodeInspector.PackageMap map = inspector.map();
        assertEquals(List.of("com.acme", "com.acme.web"), map.packages().stream().map(BytecodeInspector.Node::id).toList());
        assertEquals(1, map.packages().get(1).classes(), "the inner class does not count as a class of its own");
        assertTrue(map.links().contains(new BytecodeInspector.Link("com.acme.web", "org.springframework:spring-web", 2)),
                "both class files of the controller use spring-web");
        BytecodeInspector.Node unknown = map.libraries().stream()
                .filter(node -> node.id().equals("com.google.* (bilinmeyen)")).findFirst().orElseThrow();
        assertFalse(unknown.known());
        assertFalse(map.libraries().getFirst().id().contains("bilinmeyen"), "known libraries come first");
    }
}
