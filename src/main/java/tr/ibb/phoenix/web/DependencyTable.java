package tr.ibb.phoenix.web;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import tr.ibb.phoenix.analysis.ArtifactPresence;
import tr.ibb.phoenix.analysis.LibraryCatalogEntry;

/**
 * Tab 3 of the studio: every library of the JAR, sorted into the four groups of the filter
 * pills, with where its version came from, what the repository check said and a ready
 * Maven {@code <dependency>} block.
 *
 * @param rows   one row per library, in the catalog's order
 * @param counts how many rows each group has; every group is present, also with 0
 */
public record DependencyTable(List<Row> rows, Map<Category, Integer> counts) {

    /** The filter pills of the tab. Each library belongs to exactly one. */
    public enum Category {
        /** Confirmed in Artifactory with the version its own JAR states. */
        ARTIFACTORY,
        /** Confirmed in Artifactory with a version the application pom, Class-Path or a BOM gave. */
        BOM_POM,
        /** Not confirmed, so its JAR was copied into the project's lib/ folder. */
        LIB,
        /** Not confirmed and no JAR to copy (for example found only from the imports). */
        UNRESOLVED
    }

    /**
     * One library.
     *
     * @param versionSource where the version came from; null when it is unknown
     * @param checkedUrl    the last URL the repository check asked, or null
     * @param libPath       for {@link Category#LIB}: the JAR in the project, such as "lib/x-1.0.jar"
     * @param dependencyXml the block to paste into a pom.xml; null when the coordinate is unknown
     */
    public record Row(
            String groupId,
            String artifactId,
            String version,
            String gav,
            Category category,
            String versionSource,
            ArtifactPresence presence,
            String statusLabel,
            String checkedUrl,
            String detail,
            List<String> jarEntries,
            List<String> classPackages,
            String libPath,
            String dependencyXml) {
    }

    /** The version sources the library's own JAR gives (see LibraryVersionResolver). */
    private static final Set<String> OWN_VERSION_SOURCES = Set.of("pom.properties", "JAR manifest'i veya dosya adı");
    private static final String SYSTEM_PATH_PREFIX = "${project.basedir}/";

    /**
     * Builds the table from the recovery's library catalog. The lib/ blocks are read from the
     * generated pom.xml, so the copied block is exactly what the project already uses.
     */
    public static DependencyTable of(List<LibraryCatalogEntry> catalog, Path projectDirectory) {
        Map<String, SystemDependency> systemDependencies = readSystemDependencies(projectDirectory);
        Map<String, String> libPaths = libPathsOf(catalog);

        List<Row> rows = new ArrayList<>();
        Map<Category, Integer> counts = new EnumMap<>(Category.class);
        for (Category category : Category.values()) {
            counts.put(category, 0);
        }
        for (LibraryCatalogEntry entry : catalog) {
            Category category = categoryOf(entry);
            String libPath = null;
            String xml;
            if (category == Category.LIB) {
                libPath = entry.jarEntries().stream().map(libPaths::get).filter(path -> path != null)
                        .findFirst().orElse(null);
                SystemDependency system = libPath == null ? null : systemDependencies.get(libPath);
                xml = system == null ? null : system.xml();
            } else {
                xml = dependencyXml(entry);
            }
            List<String> checked = entry.checkedUrls();
            rows.add(new Row(entry.groupId(), entry.artifactId(), entry.version(), entry.gav(), category,
                    entry.versionSource(), entry.artifactPresence(), entry.statusLabel(),
                    checked.isEmpty() ? null : checked.getLast(), entry.detail(),
                    entry.jarEntries(), entry.classPackages(), libPath, xml));
            counts.merge(category, 1, Integer::sum);
        }
        return new DependencyTable(List.copyOf(rows), Map.copyOf(counts));
    }

    static Category categoryOf(LibraryCatalogEntry entry) {
        if (entry.artifactPresence() == ArtifactPresence.FOUND && hasText(entry.version())) {
            String source = entry.versionSource();
            return source == null || OWN_VERSION_SOURCES.contains(source) ? Category.ARTIFACTORY : Category.BOM_POM;
        }
        return entry.jarEntries().isEmpty() ? Category.UNRESOLVED : Category.LIB;
    }

    /**
     * The file name each nested JAR got in lib/. This follows MissingLibraryExtractor: the
     * catalog's order, libraries that are not FOUND, and "-2", "-3" when a name repeats.
     */
    private static Map<String, String> libPathsOf(List<LibraryCatalogEntry> catalog) {
        Map<String, String> paths = new LinkedHashMap<>();
        Set<String> usedNames = new HashSet<>();
        for (LibraryCatalogEntry entry : catalog) {
            if (entry.artifactPresence() == ArtifactPresence.FOUND) {
                continue;
            }
            for (String jarEntry : entry.jarEntries()) {
                if (paths.containsKey(jarEntry) || !jarEntry.endsWith(".jar")) {
                    continue;
                }
                String baseName = jarEntry.substring(jarEntry.lastIndexOf('/') + 1);
                String name = baseName;
                int suffix = 2;
                while (!usedNames.add(name)) {
                    name = baseName.substring(0, baseName.length() - ".jar".length()) + "-" + suffix++ + ".jar";
                }
                paths.put(jarEntry, "lib/" + name);
            }
        }
        return paths;
    }

    /** A {@code <dependency>} block in the same layout as the generated pom.xml. */
    static String dependencyXml(LibraryCatalogEntry entry) {
        if (!hasText(entry.groupId()) || !hasText(entry.artifactId())) {
            return null;
        }
        String version = hasText(entry.version())
                ? "    <version>" + escape(entry.version()) + "</version>\n"
                : "    <version><!-- sürüm bulunamadı, elle yazın --></version>\n";
        return "<dependency>\n"
                + "    <groupId>" + escape(entry.groupId()) + "</groupId>\n"
                + "    <artifactId>" + escape(entry.artifactId()) + "</artifactId>\n"
                + version
                + "</dependency>";
    }

    private record SystemDependency(String groupId, String artifactId, String version, String systemPath) {
        String xml() {
            return "<dependency>\n"
                    + "    <groupId>" + escape(groupId) + "</groupId>\n"
                    + "    <artifactId>" + escape(artifactId) + "</artifactId>\n"
                    + "    <version>" + escape(version) + "</version>\n"
                    + "    <scope>system</scope>\n"
                    + "    <systemPath>" + escape(systemPath) + "</systemPath>\n"
                    + "</dependency>";
        }
    }

    /** The system-scope dependencies of the generated pom.xml, by their lib/ path. */
    private static Map<String, SystemDependency> readSystemDependencies(Path projectDirectory) {
        Map<String, SystemDependency> result = new LinkedHashMap<>();
        Path pom = projectDirectory == null ? null : projectDirectory.resolve("pom.xml");
        if (pom == null || !Files.isRegularFile(pom)) {
            return result;
        }
        try (InputStream input = Files.newInputStream(pom)) {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setExpandEntityReferences(false);
            Document document = factory.newDocumentBuilder().parse(input);
            NodeList dependencies = document.getElementsByTagNameNS("*", "dependency");
            for (int i = 0; i < dependencies.getLength(); i++) {
                Element dependency = (Element) dependencies.item(i);
                String systemPath = childText(dependency, "systemPath");
                if (systemPath == null || !systemPath.startsWith(SYSTEM_PATH_PREFIX)) {
                    continue;
                }
                result.put(systemPath.substring(SYSTEM_PATH_PREFIX.length()), new SystemDependency(
                        childText(dependency, "groupId"), childText(dependency, "artifactId"),
                        childText(dependency, "version"), systemPath));
            }
        } catch (IOException | javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException exception) {
            // Without a readable pom the lib/ rows simply have no block to copy.
            return Map.of();
        }
        return result;
    }

    private static String childText(Element parent, String name) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element element && name.equals(element.getLocalName() != null
                    ? element.getLocalName() : element.getTagName())) {
                return element.getTextContent().trim();
            }
        }
        return null;
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
