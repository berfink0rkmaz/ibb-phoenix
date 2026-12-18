package tr.ibb.phoenix.archive;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Separates the classes a developer wrote from what tools added to the JAR.
 *
 * <p>In a Spring Boot fat JAR the application lives under {@code BOOT-INF/classes/}, while the
 * classes at the root ({@code org/springframework/boot/loader/...}) are Spring Boot's launcher.
 * The application root is taken from the manifest's {@code Spring-Boot-Classes} attribute; when
 * the manifest is missing or unreadable, the presence of {@code BOOT-INF/classes/} is used; a
 * plain JAR keeps its classes at the root.
 *
 * <p>Multi-release JARs can hold a second copy of a class under {@code META-INF/versions/<n>/}.
 * The copy at the base location is the class; versioned copies of it are skipped (and reported),
 * so a class is never counted or decompiled twice. A class that exists only under a version
 * folder is taken from the lowest version, except {@code module-info}, which belongs to Java 9+
 * only and is skipped.
 */
public final class ApplicationClassLocator {
    static final String SPRING_BOOT_CLASSES = "Spring-Boot-Classes";
    static final String BOOT_INF_CLASSES = "BOOT-INF/classes/";
    private static final String META_INF = "META-INF/";
    private static final String META_INF_VERSIONS = "META-INF/versions/";

    private ApplicationClassLocator() {
    }

    /** The application classes and the versioned copies that were left out. */
    public record Result(List<ApplicationClassEntry> classes, List<String> skippedVersionedEntries) {
        public Result {
            classes = List.copyOf(classes);
            skippedVersionedEntries = List.copyOf(skippedVersionedEntries);
        }
    }

    public static Result locate(JarFile jar) {
        String root = applicationRoot(jar);
        Map<String, ApplicationClassEntry> baseClasses = new LinkedHashMap<>();
        Map<String, VersionedEntry> versionedClasses = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();

        for (JarEntry entry : Collections.list(jar.entries())) {
            String name = entry.getName();
            if (entry.isDirectory() || !name.endsWith(".class") || !name.startsWith(root)) {
                continue;
            }
            String relative = name.substring(root.length());
            if (relative.startsWith(META_INF_VERSIONS)) {
                VersionedEntry versioned = VersionedEntry.parse(name, relative);
                if (versioned == null) {
                    skipped.add(name);
                    continue;
                }
                VersionedEntry known = versionedClasses.get(versioned.path());
                if (known == null || versioned.version() < known.version()) {
                    if (known != null) {
                        skipped.add(known.jarEntry());
                    }
                    versionedClasses.put(versioned.path(), versioned);
                } else {
                    skipped.add(name);
                }
            } else if (!relative.startsWith(META_INF)) {
                baseClasses.put(relative, new ApplicationClassEntry(name, relative));
            }
        }

        for (VersionedEntry versioned : versionedClasses.values()) {
            boolean moduleInfo = versioned.path().equals("module-info.class");
            if (baseClasses.containsKey(versioned.path()) || moduleInfo) {
                skipped.add(versioned.jarEntry());
            } else {
                baseClasses.put(versioned.path(), new ApplicationClassEntry(versioned.jarEntry(), versioned.path()));
            }
        }

        List<ApplicationClassEntry> classes = new ArrayList<>(baseClasses.values());
        classes.sort(Comparator.comparing(ApplicationClassEntry::path));
        Collections.sort(skipped);
        return new Result(classes, skipped);
    }

    /** Returns "" for a plain JAR or the folder (ending in "/") that holds the application classes. */
    static String applicationRoot(JarFile jar) {
        String fromManifest = springBootClasses(jar);
        if (fromManifest != null) {
            return fromManifest;
        }
        boolean hasBootInfClasses = jar.stream()
                .anyMatch(entry -> entry.getName().startsWith(BOOT_INF_CLASSES));
        return hasBootInfClasses ? BOOT_INF_CLASSES : "";
    }

    private static String springBootClasses(JarFile jar) {
        Manifest manifest;
        try {
            manifest = jar.getManifest();
        } catch (IOException | RuntimeException unreadable) {
            // A damaged manifest must not stop the analysis; the folder check takes over.
            return null;
        }
        if (manifest == null) {
            return null;
        }
        String value = manifest.getMainAttributes().getValue(SPRING_BOOT_CLASSES);
        if (value == null || value.isBlank() || value.contains("..")) {
            return null;
        }
        String root = value.trim();
        while (root.startsWith("/")) {
            root = root.substring(1);
        }
        if (root.isEmpty()) {
            return null;
        }
        return root.endsWith("/") ? root : root + "/";
    }

    private record VersionedEntry(String jarEntry, String path, int version) {
        /** Parses "META-INF/versions/17/com/x/A.class"; returns null when the version is not a number. */
        static VersionedEntry parse(String jarEntry, String relative) {
            int versionEnd = relative.indexOf('/', META_INF_VERSIONS.length());
            if (versionEnd < 0) {
                return null;
            }
            try {
                int version = Integer.parseInt(relative.substring(META_INF_VERSIONS.length(), versionEnd));
                return new VersionedEntry(jarEntry, relative.substring(versionEnd + 1), version);
            } catch (NumberFormatException notAVersion) {
                return null;
            }
        }
    }
}
