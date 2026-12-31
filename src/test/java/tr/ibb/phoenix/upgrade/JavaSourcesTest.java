package tr.ibb.phoenix.upgrade;

import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaSourcesTest {
    @TempDir
    Path project;

    @Test
    void findsSourcesOfAllModulesButNotTarget() throws Exception {
        write("src/main/java/a/A.java", "class A {}");
        write("src/test/java/a/ATest.java", "class ATest {}");
        write("module/src/main/java/b/B.java", "class B {}");
        write("target/generated-sources/src/main/java/C.java", "class C {}");
        write("module/target/src/main/java/D.java", "class D {}");
        write("docs/Example.java", "class Example {}");

        JavaSources sources = new JavaSources(project);

        assertEquals(List.of("module/src/main/java/b/B.java", "src/main/java/a/A.java", "src/test/java/a/ATest.java"),
                sources.files().stream().map(sources::relative).toList());
    }

    @Test
    void writingAnUnchangedFileKeepsItAsItWas() throws Exception {
        String text = "package a;\n\n//  odd   spacing kept\npublic   class A {\n\tint x =1 ;\n}\n";
        Path file = write("src/main/java/a/A.java", text);
        JavaSources sources = new JavaSources(project);

        CompilationUnit unit = sources.parse(file).orElseThrow();

        assertFalse(sources.write(file, unit));
        assertEquals(text, Files.readString(file));
    }

    @Test
    void rewritesOnlyTheChangedPart() throws Exception {
        Path file = write("src/main/java/a/A.java", "package a;\n\npublic   class A {\n\tint x =1 ;\n}\n");
        JavaSources sources = new JavaSources(project);
        CompilationUnit unit = sources.parse(file).orElseThrow();

        unit.getClassByName("A").orElseThrow().setName("B");

        assertTrue(sources.write(file, unit));
        assertEquals("package a;\n\npublic   class B {\n\tint x =1 ;\n}\n", Files.readString(file));
    }

    @Test
    void readsNewSyntaxSuchAsRecordsAndSwitchExpressions() throws Exception {
        Path file = write("src/main/java/a/P.java", "package a;\n"
                + "record P(int x, int y) {\n"
                + "  String kind() { return switch (x) { case 0 -> \"zero\"; default -> \"other\"; }; }\n"
                + "  boolean same(Object o) { return o instanceof P p && p.x == x; }\n"
                + "  String text() { return \"\"\"\n      metin\n      \"\"\"; }\n"
                + "}\n");
        JavaSources sources = new JavaSources(project);

        assertTrue(sources.parse(file).isPresent());
        assertTrue(sources.problems().isEmpty());
    }

    @Test
    void reportsBrokenAndNonUtf8FilesOnce() throws Exception {
        Path broken = write("src/main/java/a/Broken.java", "class Broken {\n  void x( {\n}\n");
        Path latin = project.resolve("src/main/java/a/Latin.java");
        Files.write(latin, new byte[] {'c', 'l', 'a', 's', 's', ' ', 'L', ' ', '{', '/', '/', (byte) 0xFE, '\n', '}'});
        JavaSources sources = new JavaSources(project);

        assertTrue(sources.parse(broken).isEmpty());
        assertTrue(sources.parse(broken).isEmpty());
        assertTrue(sources.parse(latin).isEmpty());

        List<UpgradeNote> problems = sources.problems();
        assertEquals(2, problems.size(), "each file is reported once");
        assertEquals("src/main/java/a/Broken.java", problems.get(0).file());
        assertTrue(problems.get(0).message().startsWith("Java 25 kurallarıyla ayrıştırılamadı"), problems.get(0).message());
        assertEquals(JavaSources.RULE_NAME, problems.get(0).rule());
        assertEquals("UTF-8 olarak okunamadı; dosya değiştirilmedi", problems.get(1).message());
    }

    private Path write(String relative, String text) throws Exception {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text);
    }
}
