package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.Opcodes;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JarClassAnalyzerTest {
    private final JarClassAnalyzer jarClassAnalyzer =
            new JarClassAnalyzer(new ClassFileAnalyzer());

    @Test
    void readsJavaVersionNamesAndExternalPackagesFromSimpleJar() throws Exception {
        List<ClassFileInfo> classes =
                jarClassAnalyzer.analyze(Path.of("fixtures/boot/fixture-simple.jar"));

        assertEquals(6, classes.size());
        assertTrue(classes.stream().allMatch(info ->
                info.classFileMajorVersion() == 52
                        && info.javaVersion().equals("Java 8")));

        ClassFileInfo person = classes.stream()
                .filter(info -> info.className().equals(
                        "tr.ibb.phoenix.fixture.simple.Person"))
                .findFirst()
                .orElseThrow();
        assertFalse(person.externalPackages().contains("java.io"));
        assertFalse(person.externalPackages().contains("java.lang"));
    }

    @Test
    void readsRuntimeAnnotations() throws Exception {
        String resourceName = "/" + AnnotatedSample.class.getName().replace('.', '/') + ".class";
        byte[] classBytes;
        try (var input = AnnotatedSample.class.getResourceAsStream(resourceName)) {
            if (input == null) {
                throw new AssertionError("Could not load test class bytes");
            }
            classBytes = input.readAllBytes();
        }

        ClassFileInfo info = new ClassFileAnalyzer().analyze(classBytes);

        assertTrue(info.annotations().contains("java.lang.Deprecated"));
    }

    @Test
    void filtersJdkPackagesAndTheClassItselfWhenAnalyzedAlone() {
        byte[] main = classReferencing("com/example/app/Main",
                "java/util/List", "com/example/app/Main$Inner", "com/example/app/model/Model",
                "org/slf4j/Logger", "javax/inject/Provider");

        ClassFileInfo info = new ClassFileAnalyzer().analyze(main);

        assertFalse(info.externalPackages().contains("java.util"));
        assertFalse(info.externalPackages().contains("com.example.app"), "its own inner class is not external");
        // Alone, nothing says Model belongs to the application, so its package is reported.
        assertTrue(info.externalPackages().contains("com.example.app.model"));
        assertTrue(info.externalPackages().contains("org.slf4j"));
        assertTrue(info.externalPackages().contains("javax.inject"));
    }

    @Test
    void doesNotReportSiblingPackagesOfTheApplicationAsExternal(@TempDir Path temporaryDirectory) throws Exception {
        Path jar = jar(temporaryDirectory.resolve("app.jar"), Map.of(
                "com/app/controller/UserController.class", classReferencing("com/app/controller/UserController",
                        "com/app/service/UserService", "com/app/model/User", "org/slf4j/Logger"),
                "com/app/service/UserService.class", classReferencing("com/app/service/UserService"),
                "com/app/model/User.class", classReferencing("com/app/model/User")));

        ClassFileInfo controller = jarClassAnalyzer.analyze(jar).stream()
                .filter(info -> info.className().equals("com.app.controller.UserController"))
                .findFirst().orElseThrow();

        assertEquals(List.of("org.slf4j"), controller.externalPackages());
    }

    @Test
    void keepsThePackageOfAClassThatIsNotInTheJarEvenIfTheApplicationUsesThatPackage(
            @TempDir Path temporaryDirectory) throws Exception {
        // Split package: com.acme.util.Foo is ours, com.acme.util.StringUtils comes from a library.
        Path jar = jar(temporaryDirectory.resolve("app.jar"), Map.of(
                "com/acme/util/Foo.class", classReferencing("com/acme/util/Foo", "com/acme/util/StringUtils")));

        ClassFileInfo foo = jarClassAnalyzer.analyze(jar).getFirst();

        assertEquals(List.of("com.acme.util"), foo.externalPackages());
    }

    @Test
    void skipsAnUnreadableClassAndReportsItInsteadOfStopping(@TempDir Path temporaryDirectory) throws Exception {
        Path jar = jar(temporaryDirectory.resolve("app.jar"), Map.of(
                "com/app/Good.class", classReferencing("com/app/Good"),
                "com/app/Broken.class", new byte[] {(byte) 0xCA, (byte) 0xFE, 0x00, 0x01, 0x02}));

        ClassAnalysisResult result = jarClassAnalyzer.analyzeAll(jar);

        assertEquals(List.of("com.app.Good"),
                result.classes().stream().map(ClassFileInfo::className).toList());
        assertEquals(1, result.unreadableClasses().size());
        assertEquals("com.app.Broken", result.unreadableClasses().getFirst().className());
        assertEquals("com/app/Broken.class", result.unreadableClasses().getFirst().jarEntry());
        assertFalse(result.unreadableClasses().getFirst().reason().isBlank());
    }

    /** A Java 8 class with one field per referenced type. */
    private static byte[] classReferencing(String name, String... referencedTypes) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null);
        for (int index = 0; index < referencedTypes.length; index++) {
            writer.visitField(Opcodes.ACC_PRIVATE, "field" + index,
                    "L" + referencedTypes[index] + ";", null, null).visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Path jar(Path jarPath, Map<String, byte[]> entries) throws Exception {
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jarPath))) {
            for (Map.Entry<String, byte[]> entry : new TreeMap<>(entries).entrySet()) {
                output.putNextEntry(new JarEntry(entry.getKey()));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return jarPath;
    }

    @Test
    void readsArrayMethodOwnersAsTypesInsteadOfPackageNames() {
        // Same bytecode the compiler generates for enum Renk's values(): Renk[].clone().
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC,
                "com/ornek/Renk", null, "java/lang/Object", null);
        MethodVisitor values = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "values", "()[Lcom/ornek/Renk;", null, null);
        values.visitCode();
        values.visitInsn(Opcodes.ACONST_NULL);
        values.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "[Lcom/ornek/Renk;", "clone", "()Ljava/lang/Object;", false);
        // An array of a library type must still report the library package.
        values.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "[Lorg/slf4j/Logger;", "clone", "()Ljava/lang/Object;", false);
        values.visitInsn(Opcodes.ARETURN);
        values.visitMaxs(1, 0);
        values.visitEnd();
        writer.visitEnd();

        ClassFileInfo info = new ClassFileAnalyzer().analyze(writer.toByteArray());

        assertTrue(info.externalPackages().stream().noneMatch(name -> name.startsWith("[")),
                info.externalPackages().toString());
        assertFalse(info.externalPackages().contains("com.ornek"));
        assertTrue(info.externalPackages().contains("org.slf4j"));
    }

    @Deprecated
    private static final class AnnotatedSample {
        @Deprecated
        private String oldMethod() {
            return "legacy";
        }
    }
}
