package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.web.ProjectTreeBuilder.TreeNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectTreeBuilderTest {
    @TempDir
    Path project;

    @Test
    void listsFoldersFirstAndSumsProblemsUpwards() throws Exception {
        write("src/main/java/com/acme/b/Beta.java");
        write("src/main/java/com/acme/a/Alpha.java");
        write("src/main/java/com/acme/Zed.java");
        write("pom.xml");
        write("README.md");
        write("target/classes/Alpha.class");
        FileMarkers markers = new FileMarkers(
                Map.of("src/main/java/com/acme/a/Alpha.java", 3),
                Map.of("src/main/java/com/acme/b/Beta.java", 1));

        TreeNode root = ProjectTreeBuilder.build(project, markers, false);

        assertEquals("", root.path());
        assertEquals(List.of("src", "pom.xml", "README.md"), names(root));
        assertEquals(3, root.errors());
        assertEquals(1, root.warnings());
        TreeNode acme = child(child(child(child(child(root, "src"), "main"), "java"), "com"), "acme");
        assertEquals(List.of("a", "b", "Zed.java"), names(acme));
        TreeNode alpha = child(child(acme, "a"), "Alpha.java");
        assertEquals("src/main/java/com/acme/a/Alpha.java", alpha.path());
        assertEquals(3, alpha.errors());
        assertTrue(root.children().stream().noneMatch(node -> node.name().equals("target")));
    }

    @Test
    void compactModeJoinsSingleFolderChains() throws Exception {
        write("src/main/java/com/acme/b/Beta.java");
        write("src/main/java/com/acme/a/Alpha.java");
        write("src/main/resources/application.yml");
        write("pom.xml");

        TreeNode root = ProjectTreeBuilder.build(project, FileMarkers.NONE, true);

        TreeNode main = child(root, "src/main");
        assertEquals("src/main", main.path());
        assertEquals(List.of("java/com/acme", "resources"), names(main));
        TreeNode acme = child(main, "java/com/acme");
        assertEquals("src/main/java/com/acme", acme.path());
        assertEquals(List.of("a", "b"), names(acme));
        assertEquals("src/main/java/com/acme/a/Alpha.java", child(child(acme, "a"), "Alpha.java").path());
    }

    private void write(String relative) throws Exception {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "x");
    }

    private static List<String> names(TreeNode node) {
        return node.children().stream().map(TreeNode::name).toList();
    }

    private static TreeNode child(TreeNode node, String name) {
        return node.children().stream().filter(c -> c.name().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError(name + " not in " + names(node)));
    }
}
