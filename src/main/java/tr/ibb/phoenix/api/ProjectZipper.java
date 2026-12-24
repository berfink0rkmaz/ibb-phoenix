package tr.ibb.phoenix.api;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Packs a generated project folder into a ZIP, leaving out Maven's target/ build output. */
public final class ProjectZipper {
    private ProjectZipper() {
    }

    /** Every entry is placed under {@code rootFolder}/ so the ZIP unpacks into one folder. */
    static byte[] zip(Path projectDirectory, String rootFolder) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        write(projectDirectory, rootFolder, bytes);
        return bytes.toByteArray();
    }

    /**
     * Writes the ZIP straight to {@code output}, so a large project does not have to fit in memory.
     * The output stream is not closed.
     */
    public static void write(Path projectDirectory, String rootFolder, OutputStream output) throws IOException {
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(projectDirectory)) {
            paths = walk.sorted().toList();
        }
        ZipOutputStream zip = new ZipOutputStream(output);
        for (Path path : paths) {
            Path relative = projectDirectory.relativize(path);
            if (relative.toString().isEmpty() || relative.getName(0).toString().equals("target")) {
                continue;
            }
            String entryName = rootFolder + "/" + relative.toString().replace('\\', '/');
            if (Files.isDirectory(path)) {
                zip.putNextEntry(new ZipEntry(entryName + "/"));
            } else {
                zip.putNextEntry(new ZipEntry(entryName));
                Files.copy(path, zip);
            }
            zip.closeEntry();
        }
        zip.finish();
    }
}
