package tr.ibb.phoenix.api;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Packs a generated project folder into a ZIP, leaving out Maven's target/ build output. */
final class ProjectZipper {
    private ProjectZipper() {
    }

    /** Every entry is placed under {@code rootFolder}/ so the ZIP unpacks into one folder. */
    static byte[] zip(Path projectDirectory, String rootFolder) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(projectDirectory)) {
            paths = walk.sorted().toList();
        }
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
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
        }
        return bytes.toByteArray();
    }
}
