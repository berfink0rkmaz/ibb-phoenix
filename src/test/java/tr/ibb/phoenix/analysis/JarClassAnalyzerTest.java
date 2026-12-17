package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.nio.file.Path;
import java.util.List;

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
    void filtersJdkPackagesAndTheClassPackageSubtree() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC,
                "com/example/app/Main", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE, "jdkType", "Ljava/util/List;", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PRIVATE, "ownType", "Lcom/example/app/model/Model;", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PRIVATE, "libraryType", "Lorg/slf4j/Logger;", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PRIVATE, "legacyJavaxType", "Ljavax/inject/Provider;", null, null).visitEnd();
        writer.visitEnd();

        ClassFileInfo info = new ClassFileAnalyzer().analyze(writer.toByteArray());

        assertFalse(info.externalPackages().contains("java.util"));
        assertFalse(info.externalPackages().contains("com.example.app.model"));
        assertTrue(info.externalPackages().contains("org.slf4j"));
        assertTrue(info.externalPackages().contains("javax.inject"));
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
