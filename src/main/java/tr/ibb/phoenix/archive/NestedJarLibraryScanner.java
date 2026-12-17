package tr.ibb.phoenix.archive;

import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import java.util.jar.Manifest;

/**
 * Finds dependency JARs inside Spring Boot and web application archives.
 */
@Component
public class NestedJarLibraryScanner {
    /** Reads nested dependency metadata without unpacking the outer archive to disk. */
    public List<NestedLibraryMetadata> scan(Path fatJarPath) throws IOException {
        if (fatJarPath == null || !Files.isRegularFile(fatJarPath)) {
            throw new IOException("JAR file does not exist: " + fatJarPath);
        }

        List<NestedLibraryMetadata> libraries = new ArrayList<>();
        try (JarFile fatJar = new JarFile(fatJarPath.toFile())) {
            Enumeration<JarEntry> entries = fatJar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.endsWith(".jar")
                        || !(name.startsWith("BOOT-INF/lib/") || name.startsWith("WEB-INF/lib/"))) {
                    continue;
                }
                // Read nested archives in memory instead of extracting untrusted entries.
                try (InputStream input = fatJar.getInputStream(entry)) {
                    libraries.add(readLibrary(name, input.readAllBytes()));
                }
            }
        }
        libraries.sort(Comparator
                .comparing(NestedLibraryMetadata::artifactId, Comparator.nullsLast(String::compareTo))
                .thenComparing(NestedLibraryMetadata::version, Comparator.nullsLast(String::compareTo))
                .thenComparing(NestedLibraryMetadata::jarEntry));
        return List.copyOf(libraries);
    }

    private static NestedLibraryMetadata readLibrary(String jarEntry, byte[] bytes) throws IOException {
        String groupId = null;
        String artifactId = null;
        String version = null;
        String pomEntry = null;
        String implementationTitle = null;
        String implementationVersion = null;
        TreeSet<String> classPackages = new TreeSet<>();
        List<JarMetadataReader.PropertiesEntry> pomCandidates = new ArrayList<>();

        try (JarInputStream nestedJar = new JarInputStream(new ByteArrayInputStream(bytes))) {
            Manifest manifest = nestedJar.getManifest();
            if (manifest != null) {
                implementationTitle = manifest.getMainAttributes().getValue("Implementation-Title");
                implementationVersion = manifest.getMainAttributes().getValue("Implementation-Version");
            }
            JarEntry entry;
            while ((entry = nestedJar.getNextJarEntry()) != null) {
                String name = entry.getName();
                if (!entry.isDirectory() && name.endsWith(".class") && !name.startsWith("META-INF/")) {
                    int packageSeparator = name.lastIndexOf('/');
                    if (packageSeparator > 0) {
                        classPackages.add(name.substring(0, packageSeparator).replace('/', '.'));
                    }
                }
                if (entry.isDirectory() || !name.startsWith("META-INF/maven/")
                        || !name.endsWith("/pom.properties")) {
                    continue;
                }
                Properties properties = new Properties();
                properties.load(nestedJar);
                pomCandidates.add(new JarMetadataReader.PropertiesEntry(name, properties));
            }
        }

        // A shaded library can contain the pom.properties of the libraries copied into it. The same
        // rule as for the outer JAR decides which one is the library itself; if none clearly is,
        // nothing is chosen and the file name below is used instead of a wrong coordinate.
        String fileName = jarEntry.substring(jarEntry.lastIndexOf('/') + 1);
        JarMetadataReader.PropertiesEntry selected =
                JarMetadataReader.selectPomProperties(pomCandidates, implementationTitle, fileName);
        if (selected != null) {
            groupId = selected.properties().getProperty("groupId");
            artifactId = selected.properties().getProperty("artifactId");
            version = selected.properties().getProperty("version");
            pomEntry = selected.entryName();
        }

        if (artifactId == null) {
            artifactId = implementationTitle;
        }
        if (version == null) {
            version = implementationVersion;
        }
        String filename = jarEntry.substring(jarEntry.lastIndexOf('/') + 1, jarEntry.length() - 4);
        // A manifest title may be a display name, so prefer the Maven-style filename when possible.
        if (version != null && filename.endsWith("-" + version)) {
            artifactId = filename.substring(0, filename.length() - version.length() - 1);
        } else if (artifactId == null || version == null) {
            int versionSeparator = filename.lastIndexOf('-');
            if (versionSeparator > 0) {
                String filenameVersion = filename.substring(versionSeparator + 1);
                if (!filenameVersion.isEmpty() && Character.isDigit(filenameVersion.charAt(0))) {
                    artifactId = filename.substring(0, versionSeparator);
                    version = filenameVersion;
                }
            }
        }
        return new NestedLibraryMetadata(jarEntry, groupId, artifactId, version, pomEntry, List.copyOf(classPackages));
    }
}
