package tr.ibb.phoenix.upgrade;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Opens an uploaded Maven project ZIP into a folder. The project root is the ZIP root, or the one
 * top folder that holds everything (as GitHub's "Download ZIP" makes, e.g. {@code demo-main/}).
 * macOS extras ({@code __MACOSX/}, {@code .DS_Store}) and build, version control and IDE folders are
 * left out.
 *
 * <p>Entry names are read as UTF-8; a ZIP whose names are not valid UTF-8 (Windows' own ZIP tool
 * writes Turkish names in code page 857) is read again with CP857.
 *
 * <p>Server note: reading the names is one half; writing them to disk is the other. Java writes
 * file names in the encoding the operating system's language setting gave it at start-up
 * ({@code sun.jnu.encoding}); it cannot be changed while the application runs. The server is a Mac
 * today, which always uses UTF-8, so Turkish names (ş, ğ, İ...) work. If the server moves to a Linux
 * machine whose language setting is not UTF-8 (e.g. {@code LANG=C} or {@code POSIX}), such names
 * cannot be written and the upload fails with "Malformed input or input contains unmappable
 * characters". Start the server there with a UTF-8 setting, e.g. {@code LANG=tr_TR.UTF-8} or
 * {@code LANG=C.UTF-8}. See README, "Gereksinimler".
 *
 * <p>ZIP safety (zip-slip, size and file count limits) is not handled here yet; that is step 14 of
 * the upgrade plan.
 */
final class ProjectArchiveImporter {
    private static final String MAC_FOLDER = "__MACOSX/";
    private static final String MAC_FILE = ".DS_Store";
    private static final Set<String> GRADLE_FILES = Set.of("build.gradle", "build.gradle.kts");
    private static final Charset WINDOWS_TURKISH = Charset.forName("CP857");

    private ProjectArchiveImporter() {
    }

    /**
     * Writes the project in {@code zipFile} into {@code target}.
     *
     * @throws IllegalArgumentException when the file is not a readable ZIP, is a Gradle project or
     *                                  has no pom.xml at its root (or in its one top folder)
     */
    static void extract(Path zipFile, Path target) throws IOException {
        try (ZipFile zip = open(zipFile)) {
            List<? extends ZipEntry> entries = Collections.list(zip.entries());
            String root = projectRoot(entries.stream().map(ZipEntry::getName).toList());
            Files.createDirectories(target);
            for (ZipEntry entry : entries) {
                String name = entry.getName();
                if (!name.startsWith(root) || ignored(name)) {
                    continue;
                }
                String relative = name.substring(root.length());
                if (relative.isEmpty() || insideSkippedFolder(relative)) {
                    continue;
                }
                Path destination = target.resolve(relative);
                if (entry.isDirectory()) {
                    Files.createDirectories(destination);
                } else {
                    Files.createDirectories(destination.getParent());
                    try (InputStream content = zip.getInputStream(entry)) {
                        Files.copy(content, destination, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }

    /** UTF-8 first; names that are not valid UTF-8 make the JDK refuse the ZIP, so CP857 is tried. */
    private static ZipFile open(Path zipFile) throws IOException {
        try {
            return new ZipFile(zipFile.toFile(), StandardCharsets.UTF_8);
        } catch (ZipException | IllegalArgumentException notUtf8) {
            try {
                return new ZipFile(zipFile.toFile(), WINDOWS_TURKISH);
            } catch (ZipException | IllegalArgumentException unreadable) {
                throw new IllegalArgumentException("Zip dosyası okunamadı (bozuk veya zip değil)");
            }
        }
    }

    /**
     * The entry name prefix of the project: "" when pom.xml is at the ZIP root, "name/" when all
     * entries are inside one top folder that has pom.xml. The root wins when both have one.
     */
    static String projectRoot(List<String> entryNames) {
        List<String> names = new ArrayList<>();
        for (String name : entryNames) {
            if (!ignored(name)) {
                names.add(name);
            }
        }
        if (names.contains("pom.xml")) {
            return "";
        }
        String topFolder = singleTopFolder(names);
        if (topFolder != null && names.contains(topFolder + "pom.xml")) {
            return topFolder;
        }
        boolean gradle = GRADLE_FILES.stream().anyMatch(file -> names.contains(file)
                || (topFolder != null && names.contains(topFolder + file)));
        if (gradle) {
            throw new IllegalArgumentException("Gradle projeleri desteklenmiyor");
        }
        throw new IllegalArgumentException("Zip'te pom.xml bulunamadı");
    }

    /** "demo-main/" when every entry is inside that folder; otherwise null. */
    private static String singleTopFolder(List<String> names) {
        String folder = null;
        for (String name : names) {
            int slash = name.indexOf('/');
            if (slash < 0) {
                return null; // A file at the ZIP root.
            }
            String first = name.substring(0, slash + 1);
            if (folder == null) {
                folder = first;
            } else if (!folder.equals(first)) {
                return null;
            }
        }
        return folder;
    }

    /** macOS adds __MACOSX/ (resource forks) and .DS_Store (Finder settings); neither is project content. */
    private static boolean ignored(String name) {
        if (name.startsWith(MAC_FOLDER)) {
            return true;
        }
        String withoutSlash = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        return withoutSlash.equals(MAC_FILE) || withoutSlash.endsWith("/" + MAC_FILE);
    }

    /** True when a folder on the path is target/, .git/ or an IDE folder (in any module). */
    private static boolean insideSkippedFolder(String relative) {
        String[] parts = relative.split("/");
        int folders = relative.endsWith("/") ? parts.length : parts.length - 1;
        for (int i = 0; i < folders; i++) {
            if (UpgradeJobStore.SKIPPED_FOLDERS.contains(parts[i])) {
                return true;
            }
        }
        return false;
    }
}
