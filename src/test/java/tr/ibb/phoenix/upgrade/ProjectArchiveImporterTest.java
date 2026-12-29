package tr.ibb.phoenix.upgrade;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectArchiveImporterTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void opensProjectWithPomAtTheRoot() throws Exception {
        Path zip = zip(StandardCharsets.UTF_8, entries(
                "pom.xml", "<project/>",
                "src/main/java/a/App.java", "class App {}",
                "module/pom.xml", "<module/>"));
        Path target = temporaryDirectory.resolve("before");

        ProjectArchiveImporter.extract(zip, target);

        assertEquals("<project/>", Files.readString(target.resolve("pom.xml")));
        assertEquals("class App {}", Files.readString(target.resolve("src/main/java/a/App.java")));
        assertEquals("<module/>", Files.readString(target.resolve("module/pom.xml")));
    }

    @Test
    void stripsTheOneTopFolderAndLeavesMacFilesOut() throws Exception {
        Path zip = zip(StandardCharsets.UTF_8, entries(
                "demo-main/", null,
                "demo-main/pom.xml", "<project/>",
                "demo-main/.DS_Store", "x",
                "demo-main/src/main/java/a/App.java", "class App {}",
                "demo-main/src/.DS_Store", "x",
                "__MACOSX/", null,
                "__MACOSX/demo-main/._pom.xml", "x",
                ".DS_Store", "x"));
        Path target = temporaryDirectory.resolve("before");

        ProjectArchiveImporter.extract(zip, target);

        assertEquals("<project/>", Files.readString(target.resolve("pom.xml")));
        assertTrue(Files.exists(target.resolve("src/main/java/a/App.java")));
        assertFalse(Files.exists(target.resolve("demo-main")));
        assertFalse(Files.exists(target.resolve(".DS_Store")));
        assertFalse(Files.exists(target.resolve("src/.DS_Store")));
        assertFalse(Files.exists(target.resolve("__MACOSX")));
    }

    @Test
    void leavesBuildVersionControlAndIdeFoldersOut() throws Exception {
        Path zip = zip(StandardCharsets.UTF_8, entries(
                "pom.xml", "<project/>",
                "target/", null,
                "target/app.jar", "x",
                "module/target/classes/A.class", "x",
                ".git/HEAD", "x",
                ".idea/misc.xml", "x",
                ".vscode/settings.json", "x",
                ".settings/org.eclipse.jdt.core.prefs", "x",
                "src/main/resources/target.txt", "kept"));
        Path target = temporaryDirectory.resolve("before");

        ProjectArchiveImporter.extract(zip, target);

        for (String skipped : new String[] {"target", "module/target", ".git", ".idea", ".vscode", ".settings"}) {
            assertFalse(Files.exists(target.resolve(skipped)), skipped);
        }
        assertEquals("kept", Files.readString(target.resolve("src/main/resources/target.txt")),
                "only folders named target are skipped, not files");
    }

    @Test
    void readsWindowsTurkishNamesWithCp857() throws Exception {
        Path zip = zip(Charset.forName("CP857"), entries(
                "proje/pom.xml", "<project/>",
                "proje/src/main/resources/şehir_ğüİ.txt", "ok"));
        Path target = temporaryDirectory.resolve("before");

        ProjectArchiveImporter.extract(zip, target);

        assertEquals("ok", Files.readString(target.resolve("src/main/resources/şehir_ğüİ.txt")));
    }

    @Test
    void rootPomWinsOverModulePoms() {
        assertEquals("", ProjectArchiveImporter.projectRoot(java.util.List.of("pom.xml", "a/pom.xml")));
        assertEquals("demo/", ProjectArchiveImporter.projectRoot(java.util.List.of("demo/pom.xml", "demo/a/pom.xml")));
    }

    @Test
    void refusesGradleProjects() {
        IllegalArgumentException atRoot = assertThrows(IllegalArgumentException.class,
                () -> ProjectArchiveImporter.projectRoot(java.util.List.of("build.gradle", "src/A.java")));
        IllegalArgumentException inFolder = assertThrows(IllegalArgumentException.class,
                () -> ProjectArchiveImporter.projectRoot(java.util.List.of("demo/build.gradle.kts")));
        assertEquals("Gradle projeleri desteklenmiyor", atRoot.getMessage());
        assertEquals("Gradle projeleri desteklenmiyor", inFolder.getMessage());
    }

    @Test
    void refusesZipWithoutPom() {
        // Two top folders: deeper poms are modules, not a project root.
        IllegalArgumentException noRoot = assertThrows(IllegalArgumentException.class,
                () -> ProjectArchiveImporter.projectRoot(java.util.List.of("a/pom.xml", "b/pom.xml")));
        IllegalArgumentException tooDeep = assertThrows(IllegalArgumentException.class,
                () -> ProjectArchiveImporter.projectRoot(java.util.List.of("x/y/pom.xml")));
        assertEquals("Zip'te pom.xml bulunamadı", noRoot.getMessage());
        assertEquals("Zip'te pom.xml bulunamadı", tooDeep.getMessage());
    }

    @Test
    void refusesFileThatIsNotZip() throws Exception {
        Path notZip = Files.writeString(temporaryDirectory.resolve("notes.zip"), "not a zip");

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> ProjectArchiveImporter.extract(notZip, temporaryDirectory.resolve("before")));
        assertEquals("Zip dosyası okunamadı (bozuk veya zip değil)", error.getMessage());
    }

    /** name, content pairs; a null content makes a folder entry. */
    static Map<String, String> entries(String... pairs) {
        Map<String, String> entries = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            entries.put(pairs[i], pairs[i + 1]);
        }
        return entries;
    }

    private Path zip(Charset names, Map<String, String> entries) throws IOException {
        Path zip = Files.createTempFile(temporaryDirectory, "project", ".zip");
        writeZip(zip, names, entries);
        return zip;
    }

    static void writeZip(Path zip, Charset names, Map<String, String> entries) throws IOException {
        try (OutputStream file = Files.newOutputStream(zip); ZipOutputStream out = new ZipOutputStream(file, names)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                if (entry.getValue() != null) {
                    out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                }
                out.closeEntry();
            }
        }
    }
}
