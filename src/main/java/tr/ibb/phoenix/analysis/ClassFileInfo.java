package tr.ibb.phoenix.analysis;

import java.util.List;

/**
 * Stores the analysis results for one class file.
 */
public record ClassFileInfo(
        String className,
        int classFileMajorVersion,
        String javaVersion,
        List<String> annotations,
        List<String> externalPackages) {

    public ClassFileInfo {
        annotations = List.copyOf(annotations);
        externalPackages = List.copyOf(externalPackages);
    }
}
