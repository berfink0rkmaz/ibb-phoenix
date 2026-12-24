package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.analysis.ManualReviewItem;
import tr.ibb.phoenix.analysis.MavenBuildStatus;
import tr.ibb.phoenix.analysis.ProjectSummaryReport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResolutionCenterTest {
    @TempDir
    Path project;

    @Test
    void tagsEveryItemAndPointsToTheFileAndLine() throws Exception {
        Path source = Files.createDirectories(project.resolve("src/main/java/com/acme"));
        Files.writeString(source.resolve("App.java"), "class App {}");
        Files.writeString(project.resolve("pom.xml"), "<project/>");
        ProjectSummaryReport summary = new ProjectSummaryReport(2, 1, List.of("com.acme.App"), List.of("com.acme.Gone"),
                List.of("com.x:missing:1.0"), List.of(), List.of(
                        new ManualReviewItem("src/main/java/com/acme/App.java:12:5", "cannot find symbol"),
                        new ManualReviewItem("BOOT-INF/classes/com/acme/App$1.class", "Generated source contains a decompilation failure marker"),
                        new ManualReviewItem("com/acme/Broken.class", "Sınıf dosyası okunamadı, bozuk olabilir; analizde atlandı (bad magic)."),
                        new ManualReviewItem("com.x:missing:1.0", "Artifactory'de bulunamadı"),
                        new ManualReviewItem("pom.xml", "JAR Java 6 hedefiyle derlenmiş"),
                        new ManualReviewItem("src/main/java/com/acme/Gone.java:3", "error in a file that is not there")),
                MavenBuildStatus.FAILED, "özet");

        ResolutionCenter center = ResolutionCenter.of(summary, project);

        List<ResolutionCenter.Item> items = center.items();
        assertEquals(List.of(ResolutionCenter.Category.COMPILE, ResolutionCenter.Category.DECOMPILE,
                        ResolutionCenter.Category.UNREADABLE, ResolutionCenter.Category.DEPENDENCY,
                        ResolutionCenter.Category.PROJECT, ResolutionCenter.Category.COMPILE),
                items.stream().map(ResolutionCenter.Item::category).toList());
        assertEquals("src/main/java/com/acme/App.java", items.get(0).sourceFile());
        assertEquals(12, items.get(0).line());
        assertTrue(items.get(0).diffable());
        assertEquals("src/main/java/com/acme/App.java", items.get(1).sourceFile(), "an inner class opens its outer file");
        assertNull(items.get(2).sourceFile());
        assertEquals("pom.xml", items.get(4).sourceFile());
        assertFalse(items.get(4).diffable());
        assertNull(items.get(5).sourceFile(), "a file that is not in the project gets no button");
        assertEquals(2, center.counts().get(ResolutionCenter.Category.COMPILE));
        assertEquals("src/main/java/com/acme/App.java:12:5|cannot find symbol", items.get(0).key());
    }
}
