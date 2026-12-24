package tr.ibb.phoenix.web;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tr.ibb.phoenix.analysis.ManualReviewItem;
import tr.ibb.phoenix.analysis.ProjectSummaryReport;

/**
 * Tab 5 of the studio: the report's "to review by hand" list, each item with a category and,
 * where it points to a source file, the file and line the studio can open.
 *
 * @param items  in the report's order
 * @param counts how many items each category has
 */
public record ResolutionCenter(List<Item> items, java.util.Map<Category, Integer> counts) {

    /** The tags of the list. */
    public enum Category {
        /** A javac error at a file and line. */
        COMPILE,
        /** A class a decompiler could not turn into clean source. */
        DECOMPILE,
        /** A class file ASM could not read. */
        UNREADABLE,
        /** A library Artifactory did not confirm. */
        DEPENDENCY,
        /** The pom.xml, the Maven build as a whole, or other notes. */
        PROJECT
    }

    /**
     * One thing to review.
     *
     * @param key        stable text the page uses to remember the "reviewed" tick
     * @param item       what the report names: a file:line, a class file, a library or "pom.xml"
     * @param sourceFile the project file to open, when there is one in the project
     * @param line       the line to go to, or null
     * @param diffable   true when the CFR ↔ Vineflower tab can show this class
     */
    public record Item(
            String key,
            Category category,
            String item,
            String reason,
            String sourceFile,
            Integer line,
            boolean diffable) {
    }

    /** "src/main/java/a/B.java:12" or "src/main/java/a/B.java:12:5". */
    private static final Pattern FILE_LINE = Pattern.compile("^(.+\\.java):(\\d+)(?::\\d+)?$");

    /** Builds the list from the job's current summary report. */
    public static ResolutionCenter of(ProjectSummaryReport summary, Path projectDirectory) {
        Set<String> libraries = new HashSet<>();
        libraries.addAll(summary.librariesNotFound());
        libraries.addAll(summary.librariesUnverified());

        List<Item> items = new ArrayList<>();
        java.util.Map<Category, Integer> counts = new java.util.EnumMap<>(Category.class);
        for (Category category : Category.values()) {
            counts.put(category, 0);
        }
        for (ManualReviewItem action : summary.manualActions()) {
            Item item = itemOf(action, libraries, projectDirectory);
            items.add(item);
            counts.merge(item.category(), 1, Integer::sum);
        }
        return new ResolutionCenter(List.copyOf(items), java.util.Map.copyOf(counts));
    }

    private static Item itemOf(ManualReviewItem action, Set<String> libraries, Path project) {
        String name = action.item() == null ? "" : action.item();
        String reason = action.reason() == null ? "" : action.reason();
        String key = name + "|" + reason;

        Matcher fileLine = FILE_LINE.matcher(name);
        if (fileLine.matches()) {
            String file = existing(project, fileLine.group(1));
            return new Item(key, Category.COMPILE, name, reason, file,
                    Integer.parseInt(fileLine.group(2)), isJavaSource(file));
        }
        if (name.endsWith(".class")) {
            String file = existing(project, FileMarkers.sourceFileOf(name));
            Category category = reason.startsWith("Sınıf dosyası okunamadı") ? Category.UNREADABLE : Category.DECOMPILE;
            return new Item(key, category, name, reason, file, null,
                    category == Category.DECOMPILE && isJavaSource(file));
        }
        if (reason.startsWith("Kaynak dosya üretilemedi")) {
            return new Item(key, Category.DECOMPILE, name, reason, null, null, false);
        }
        if (libraries.contains(name)) {
            return new Item(key, Category.DEPENDENCY, name, reason, null, null, false);
        }
        if ("pom.xml".equals(name)) {
            return new Item(key, Category.PROJECT, name, reason, existing(project, "pom.xml"), null, false);
        }
        // A class name without a path (older reports) still opens if its file is in the project.
        if (name.matches("[\\w$.]+") && name.contains(".") && !name.contains(":")) {
            String file = existing(project, FileMarkers.sourceFileOf(name.replace('.', '/') + ".class"));
            if (file != null) {
                return new Item(key, Category.DECOMPILE, name, reason, file, null, true);
            }
        }
        return new Item(key, Category.PROJECT, name, reason, null, null, false);
    }

    /** The path when it is a regular file inside the project, otherwise null. */
    private static String existing(Path project, String relative) {
        if (project == null || relative == null) {
            return null;
        }
        return ProjectFiles.resolveInside(project, relative)
                .filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                .map(ignored -> relative)
                .orElse(null);
    }

    private static boolean isJavaSource(String file) {
        return file != null && file.startsWith(FileMarkers.SOURCE_ROOT) && file.endsWith(".java");
    }
}
