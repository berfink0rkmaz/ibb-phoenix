package tr.ibb.phoenix.analysis;

import java.util.List;

/** The classes that could be analyzed and the ones that were skipped because they are unreadable. */
public record ClassAnalysisResult(List<ClassFileInfo> classes, List<UnreadableClass> unreadableClasses) {
    public ClassAnalysisResult {
        classes = List.copyOf(classes);
        unreadableClasses = List.copyOf(unreadableClasses);
    }
}
