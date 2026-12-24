package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.web.SourceCrossReferenceService.Usage;
import tr.ibb.phoenix.web.SourceCrossReferenceService.UsageKind;
import tr.ibb.phoenix.web.SourceCrossReferenceService.UsageReport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceCrossReferenceServiceTest {
    @TempDir
    Path project;

    private final SourceCrossReferenceService service = new SourceCrossReferenceService();

    @Test
    void groupsImportsFieldsAndCalls() throws Exception {
        Path target = write("com/acme/repo/UserRepository.java", """
                package com.acme.repo;
                public class UserRepository {
                    public String find(int id) { return "u" + id; }
                    public static UserRepository create() { return new UserRepository(); }
                }
                """);
        write("com/acme/web/UserController.java", """
                package com.acme.web;

                import com.acme.repo.UserRepository;
                import java.util.List;

                public class UserController {
                    @Autowired
                    private UserRepository userRepository;
                    private final List<UserRepository> backups;
                    private final UserRepository spare = new UserRepository();

                    public UserController(List<UserRepository> backups) {
                        this.backups = backups;
                    }

                    public String show(int id) {
                        return this.userRepository.find(id);
                    }

                    public void reset() {
                        UserRepository fresh = UserRepository.create();
                        fresh.find(1);
                    }
                }
                """);

        UsageReport report = service.findUsages(project, target);

        assertEquals("com.acme.repo.UserRepository", report.className());
        assertEquals(List.of(
                new Usage(UsageKind.IMPORT, "src/main/java/com/acme/web/UserController.java", 3, "import com.acme.repo.UserRepository;"),
                new Usage(UsageKind.FIELD, "src/main/java/com/acme/web/UserController.java", 8, "private UserRepository userRepository;"),
                new Usage(UsageKind.FIELD, "src/main/java/com/acme/web/UserController.java", 9, "private final List<UserRepository> backups;"),
                new Usage(UsageKind.FIELD, "src/main/java/com/acme/web/UserController.java", 10, "private final UserRepository spare = new UserRepository();"),
                new Usage(UsageKind.CALL, "src/main/java/com/acme/web/UserController.java", 17, "return this.userRepository.find(id);"),
                new Usage(UsageKind.CALL, "src/main/java/com/acme/web/UserController.java", 21, "UserRepository fresh = UserRepository.create();"),
                new Usage(UsageKind.CALL, "src/main/java/com/acme/web/UserController.java", 22, "fresh.find(1);")),
                report.usages());
    }

    @Test
    void samePackageNeedsNoImportButOtherPackagesDo() throws Exception {
        Path target = write("a/Greeting.java", "package a;\npublic class Greeting { }\n");
        write("a/Service.java", "package a;\npublic class Service {\n    public Object make() {\n        return new Greeting();\n    }\n}\n");
        // Another package with a class of the same simple name, and no import: not a use.
        write("b/Other.java", "package b;\npublic class Other {\n    Object x = new Greeting();\n}\n");

        UsageReport report = service.findUsages(project, target);

        assertEquals(1, report.usages().size(), report.usages().toString());
        assertEquals("src/main/java/a/Service.java", report.usages().getFirst().path());
        assertEquals(4, report.usages().getFirst().line());
    }

    @Test
    void ignoresCommentsStringsAndTheClassItself() throws Exception {
        Path target = write("a/Person.java", "package a;\npublic class Person {\n    Person copy() { return new Person(); }\n}\n");
        write("a/Notes.java", """
                package a;
                // Person is mentioned here only in a comment: new Person()
                public class Notes {
                    /* Person.create() */
                    String text = "new Person()";
                }
                """);

        assertTrue(service.findUsages(project, target).usages().isEmpty());
    }

    @Test
    void wildcardImportCountsAsImport() throws Exception {
        Path target = write("a/Person.java", "package a;\npublic class Person { }\n");
        write("b/Use.java", "package b;\nimport a.*;\npublic class Use {\n    private Person person;\n}\n");

        List<UsageKind> kinds = service.findUsages(project, target).usages().stream().map(Usage::kind).toList();

        assertEquals(List.of(UsageKind.IMPORT, UsageKind.FIELD), kinds);
    }

    private Path write(String relative, String content) throws Exception {
        Path file = project.resolve("src/main/java").resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return file;
    }
}
