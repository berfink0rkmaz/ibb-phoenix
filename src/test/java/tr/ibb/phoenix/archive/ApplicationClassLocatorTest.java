package tr.ibb.phoenix.archive;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationClassLocatorTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void keepsOnlyTheApplicationClassesOfASpringBootJar() throws Exception {
        ApplicationClassLocator.Result result = locate(Path.of("fixtures/boot/fixture-boot.jar"));

        assertEquals(List.of(
                "tr/ibb/phoenix/fixture/boot/FixtureBootApplication.class",
                "tr/ibb/phoenix/fixture/boot/FixtureController.class"), paths(result));
        assertTrue(result.classes().stream().allMatch(entry -> entry.jarEntry().startsWith("BOOT-INF/classes/")));
        assertTrue(result.classes().stream().noneMatch(entry -> entry.path().contains("boot/loader")),
                "Spring Boot launcher classes are not application classes");
    }

    @Test
    void keepsEveryRootClassOfAPlainJar() throws Exception {
        ApplicationClassLocator.Result result = locate(Path.of("fixtures/boot/fixture-simple.jar"));

        assertEquals(6, result.classes().size());
        assertTrue(result.classes().stream().allMatch(entry -> entry.jarEntry().equals(entry.path())));
    }

    @Test
    void findsBootInfClassesWhenTheManifestIsMissing() throws Exception {
        Path jar = jar(null,
                "org/springframework/boot/loader/JarLauncher.class",
                "BOOT-INF/classes/com/x/App.class");

        assertEquals(List.of("com/x/App.class"), paths(locate(jar)));
    }

    @Test
    void findsBootInfClassesWhenTheManifestCannotBeRead() throws Exception {
        Path jar = jar("this line is not a manifest header\n",
                "org/springframework/boot/loader/JarLauncher.class",
                "BOOT-INF/classes/com/x/App.class");

        assertEquals(List.of("com/x/App.class"), paths(locate(jar)));
    }

    @Test
    void usesTheFolderNamedInTheManifest() throws Exception {
        Path jar = jar("Manifest-Version: 1.0\nSpring-Boot-Classes: app/classes\n\n",
                "org/springframework/boot/loader/JarLauncher.class",
                "app/classes/com/x/App.class");

        assertEquals(List.of("com/x/App.class"), paths(locate(jar)));
    }

    @Test
    void keepsTheBaseClassAndSkipsVersionSpecificCopies() throws Exception {
        Path jar = jar(null,
                "com/x/A.class",
                "META-INF/versions/17/com/x/A.class",
                "META-INF/versions/17/com/x/OnlyNew.class",
                "META-INF/versions/11/com/x/OnlyNew.class",
                "META-INF/versions/9/module-info.class");

        ApplicationClassLocator.Result result = locate(jar);

        assertEquals(List.of("com/x/A.class", "com/x/OnlyNew.class"), paths(result));
        assertEquals("com/x/A.class", result.classes().get(0).jarEntry(), "the base copy is used");
        assertEquals("META-INF/versions/11/com/x/OnlyNew.class", result.classes().get(1).jarEntry(),
                "a class that exists only in version folders is taken from the lowest version");
        assertEquals(List.of(
                "META-INF/versions/17/com/x/A.class",
                "META-INF/versions/17/com/x/OnlyNew.class",
                "META-INF/versions/9/module-info.class"), result.skippedVersionedEntries());
    }

    @Test
    void marksInnerClassesAndPackageDescriptorsAsNotTopLevel() {
        assertTrue(new ApplicationClassEntry("com/x/A.class", "com/x/A.class").topLevel());
        assertFalse(new ApplicationClassEntry("com/x/A$1.class", "com/x/A$1.class").topLevel());
        assertFalse(new ApplicationClassEntry("com/x/package-info.class", "com/x/package-info.class").topLevel());
        assertFalse(new ApplicationClassEntry("module-info.class", "module-info.class").topLevel());
        assertEquals("com.x.A$1", new ApplicationClassEntry("BOOT-INF/classes/com/x/A$1.class", "com/x/A$1.class")
                .className());
    }

    private static ApplicationClassLocator.Result locate(Path jar) throws Exception {
        try (JarFile jarFile = new JarFile(jar.toFile())) {
            return ApplicationClassLocator.locate(jarFile);
        }
    }

    private static List<String> paths(ApplicationClassLocator.Result result) {
        return result.classes().stream().map(ApplicationClassEntry::path).toList();
    }

    /** Builds a JAR whose class entries contain one dummy byte; manifestText null means no manifest. */
    private Path jar(String manifestText, String... entries) throws Exception {
        Path jar = Files.createTempFile(temporaryDirectory, "sample", ".jar");
        try (OutputStream file = Files.newOutputStream(jar);
             JarOutputStream output = new JarOutputStream(file)) {
            if (manifestText != null) {
                output.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
                output.write(manifestText.getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
            for (String entry : entries) {
                output.putNextEntry(new ZipEntry(entry));
                output.write(1);
                output.closeEntry();
            }
        }
        return jar;
    }
}
