package tr.ibb.phoenix.web;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import tr.ibb.phoenix.analysis.ClassFileInfo;
import tr.ibb.phoenix.analysis.JarAnalysisReport;
import tr.ibb.phoenix.analysis.LibraryCatalogEntry;
import tr.ibb.phoenix.analysis.PackageLibraryMatch;
import tr.ibb.phoenix.analysis.UnreadableClass;
import tr.ibb.phoenix.archive.ApplicationClassEntry;

/**
 * Tab 4 of the studio: what ASM read from every application class, the class files it could
 * not read, and a map from the application's packages to the libraries they use.
 *
 * @param classes    every class ASM read, top-level classes and inner classes
 * @param unreadable class files ASM could not parse; shown in the warning band
 * @param map        application packages, libraries and the links between them
 */
public record BytecodeInspector(List<ClassRow> classes, List<UnreadableClass> unreadable, PackageMap map) {

    /**
     * One class.
     *
     * @param jarEntry   the entry inside the JAR, such as "BOOT-INF/classes/com/x/A.class"; null if unknown
     * @param sourceFile the .java file the class was decompiled into, for "open in the code studio"
     * @param libraries  one item per external package: the package and the library it belongs to
     */
    public record ClassRow(
            String className,
            String packageName,
            String simpleName,
            boolean topLevel,
            int majorVersion,
            String javaVersion,
            String jarEntry,
            String sourceFile,
            List<String> annotations,
            List<ExternalPackage> libraries) {
    }

    /** An external package a class uses; {@code library} is null when no library is known for it. */
    public record ExternalPackage(String packageName, String library) {
    }

    /**
     * The package map. Libraries also include an "unknown" node per package family that no
     * library in the catalog explains, so no link is lost.
     */
    public record PackageMap(List<Node> packages, List<Node> libraries, List<Link> links) {
    }

    /**
     * @param id      the package name, or the library label
     * @param classes how many classes are in the package, or use the library
     * @param known   for libraries: false for a package family no catalog entry explains
     */
    public record Node(String id, int classes, boolean known) {
    }

    /** {@code classes} application classes of {@code from} use {@code to}. */
    public record Link(String from, String to, int classes) {
    }

    /** Builds the tab's data from the recovery's analysis report. */
    public static BytecodeInspector of(JarAnalysisReport report) {
        LibraryIndex index = new LibraryIndex(report.libraryCatalog(), report.packageLibraryMatches());
        Map<String, String> jarEntries = new HashMap<>();
        if (report.jarContents() != null) {
            for (ApplicationClassEntry entry : report.jarContents().applicationClasses()) {
                jarEntries.put(entry.className(), entry.jarEntry());
            }
        }

        List<ClassRow> rows = new ArrayList<>();
        Map<String, Integer> packageSizes = new TreeMap<>();
        Map<String, Integer> librarySizes = new TreeMap<>();
        Map<String, Boolean> libraryKnown = new HashMap<>();
        Map<String, Map<String, Integer>> links = new TreeMap<>();

        for (ClassFileInfo info : report.classes()) {
            String className = info.className();
            int dot = className.lastIndexOf('.');
            String packageName = dot < 0 ? "" : className.substring(0, dot);
            String simpleName = className.substring(dot + 1);
            String jarEntry = jarEntries.get(className);
            String sourceFile = FileMarkers.sourceFileOf(jarEntry != null ? jarEntry
                    : className.replace('.', '/') + ".class");

            List<ExternalPackage> libraries = new ArrayList<>();
            Set<String> librariesOfClass = new LinkedHashSet<>();
            for (String external : info.externalPackages()) {
                String library = index.libraryOf(external);
                libraries.add(new ExternalPackage(external, library));
                String node = library != null ? library : LibraryIndex.unknownLabel(external);
                libraryKnown.putIfAbsent(node, library != null);
                librariesOfClass.add(node);
            }
            boolean topLevel = ApplicationClassEntry.isTopLevelClassName(className);
            rows.add(new ClassRow(className, packageName, simpleName, topLevel,
                    info.classFileMajorVersion(), info.javaVersion(), jarEntry, sourceFile,
                    info.annotations(), List.copyOf(libraries)));

            // Package size counts top-level classes; a link counts every class file that uses the library.
            String mapPackage = packageName.isEmpty() ? "(varsayılan paket)" : packageName;
            if (topLevel) {
                packageSizes.merge(mapPackage, 1, Integer::sum);
            }
            for (String library : librariesOfClass) {
                links.computeIfAbsent(mapPackage, ignored -> new TreeMap<>()).merge(library, 1, Integer::sum);
            }
        }

        rows.sort(Comparator.comparing(ClassRow::className));
        List<Link> linkList = new ArrayList<>();
        links.forEach((from, targets) -> targets.forEach((to, count) -> {
            linkList.add(new Link(from, to, count));
            librarySizes.merge(to, count, Integer::sum);
            packageSizes.putIfAbsent(from, 0);
        }));
        List<Node> packageNodes = packageSizes.entrySet().stream()
                .map(entry -> new Node(entry.getKey(), entry.getValue(), true))
                .toList();
        List<Node> libraryNodes = librarySizes.entrySet().stream()
                .map(entry -> new Node(entry.getKey(), entry.getValue(), libraryKnown.getOrDefault(entry.getKey(), false)))
                .sorted(Comparator.comparing(Node::known).reversed().thenComparing(Node::id))
                .toList();
        return new BytecodeInspector(List.copyOf(rows), report.unreadableClasses(),
                new PackageMap(packageNodes, libraryNodes, List.copyOf(linkList)));
    }

    /** Finds the library of a package by the longest known package prefix. */
    static final class LibraryIndex {
        private final Map<String, String> libraryByPackage = new LinkedHashMap<>();

        LibraryIndex(List<LibraryCatalogEntry> catalog, List<PackageLibraryMatch> matches) {
            for (LibraryCatalogEntry entry : catalog) {
                String label = labelOf(entry);
                if (label == null) {
                    continue;
                }
                for (String packageName : entry.classPackages()) {
                    libraryByPackage.putIfAbsent(packageName, label);
                }
            }
            for (PackageLibraryMatch match : matches) {
                if (match.groupId() != null && match.artifactId() != null) {
                    libraryByPackage.putIfAbsent(match.packageName(), match.groupId() + ":" + match.artifactId());
                }
            }
        }

        String libraryOf(String packageName) {
            String candidate = packageName;
            while (true) {
                String library = libraryByPackage.get(candidate);
                if (library != null) {
                    return library;
                }
                int dot = candidate.lastIndexOf('.');
                if (dot < 0) {
                    return null;
                }
                candidate = candidate.substring(0, dot);
            }
        }

        /** "com.google.common.collect" → "com.google.* (bilinmeyen)": the first two parts of the name. */
        static String unknownLabel(String packageName) {
            String[] parts = packageName.split("\\.");
            String family = parts.length >= 2 ? parts[0] + "." + parts[1] : parts[0];
            return family + ".* (bilinmeyen)";
        }

        private static String labelOf(LibraryCatalogEntry entry) {
            if (entry.groupId() != null && entry.artifactId() != null) {
                return entry.groupId() + ":" + entry.artifactId();
            }
            if (!entry.jarEntries().isEmpty()) {
                String jar = entry.jarEntries().getFirst();
                return jar.substring(jar.lastIndexOf('/') + 1);
            }
            return null;
        }
    }
}
