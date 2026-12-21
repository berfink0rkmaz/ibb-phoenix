package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import tr.ibb.phoenix.archive.JarMetadata;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/** Writes a Maven POM from the analyzed Java version and confirmed dependencies. */
@Component
public class MavenPomGenerator {
    private static final String POM_NAMESPACE = "http://maven.apache.org/POM/4.0.0";
    private static final String XSI_NAMESPACE = "http://www.w3.org/2001/XMLSchema-instance";
    /** Current JDKs (21+) cannot compile for releases below 8, so older JARs are built as Java 8. */
    static final int MINIMUM_JAVA_RELEASE = 8;

    /** Creates pom.xml and returns the detected Java release and declared coordinates. */
    public PomGenerationResult generate(Path projectDirectory, JarAnalysisReport report) throws IOException {
        return generate(projectDirectory, report, List.of());
    }

    /** Also declares copied fallback JARs so Maven adds them to the generated project's classpath. */
    public PomGenerationResult generate(
            Path projectDirectory, JarAnalysisReport report, List<String> localLibraries) throws IOException {
        if (projectDirectory == null || report == null) {
            throw new IllegalArgumentException("Project directory and analysis report are required");
        }
        int javaRelease = determineJavaRelease(report);
        List<LibraryCoordinate> dependencies = report.libraryCatalog().stream()
                .filter(entry -> entry.artifactPresence() == ArtifactPresence.FOUND)
                .filter(entry -> hasText(entry.groupId())
                        && hasText(entry.artifactId()) && hasText(entry.version()))
                .map(entry -> new LibraryCoordinate(entry.groupId(), entry.artifactId()))
                .distinct()
                .sorted(Comparator.comparing(LibraryCoordinate::gav))
                .toList();

        Path projectRoot = projectDirectory.toAbsolutePath().normalize();
        Files.createDirectories(projectRoot);
        Path pomFile = projectRoot.resolve("pom.xml");
        try {
            writePom(pomFile, report.mavenMetadata(), javaRelease, dependencies,
                    report.libraryCatalog(), localLibraries);
        } catch (Exception exception) {
            throw new IOException("Could not write generated Maven POM", exception);
        }
        return new PomGenerationResult(
                pomFile, javaRelease, dependencies.stream().map(LibraryCoordinate::gav).toList());
    }

    private static int determineJavaRelease(JarAnalysisReport report) throws IOException {
        int majorVersion = report.classes().stream()
                .mapToInt(ClassFileInfo::classFileMajorVersion)
                .max()
                .orElseThrow(() -> new IOException("No class files were available to determine the Java version"));
        if (majorVersion < 45) {
            throw new IOException("Unsupported class file version: " + majorVersion);
        }
        // A Java 5-7 JAR would otherwise stop the build at once with "release version not supported".
        return Math.max(MINIMUM_JAVA_RELEASE, majorVersion - 44);
    }

    private static void writePom(
            Path pomFile,
            JarMetadata metadata,
            int javaRelease,
            List<LibraryCoordinate> dependencies,
            List<LibraryCatalogEntry> catalog,
            List<String> localLibraries) throws Exception {
        DocumentBuilderFactory documentFactory = DocumentBuilderFactory.newInstance();
        documentFactory.setNamespaceAware(true);
        Document document = documentFactory.newDocumentBuilder().newDocument();
        Element project = document.createElementNS(POM_NAMESPACE, "project");
        project.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns", POM_NAMESPACE);
        project.setAttributeNS(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:xsi", XSI_NAMESPACE);
        project.setAttributeNS(XSI_NAMESPACE, "xsi:schemaLocation",
                POM_NAMESPACE + " https://maven.apache.org/xsd/maven-4.0.0.xsd");
        document.appendChild(project);

        String artifactId = projectArtifactId(metadata);
        addElement(document, project, "modelVersion", "4.0.0");
        addElement(document, project, "groupId", projectGroupId(metadata));
        addElement(document, project, "artifactId", artifactId);
        addElement(document, project, "version", projectVersion(metadata));
        addElement(document, project, "name", artifactId);

        Element properties = addElement(document, project, "properties", null);
        addElement(document, properties, "maven.compiler.release", Integer.toString(javaRelease));
        addElement(document, properties, "project.build.sourceEncoding", "UTF-8");

        Element build = addElement(document, project, "build", null);
        Element plugins = addElement(document, build, "plugins", null);
        Element compilerPlugin = addElement(document, plugins, "plugin", null);
        addElement(document, compilerPlugin, "groupId", "org.apache.maven.plugins");
        addElement(document, compilerPlugin, "artifactId", "maven-compiler-plugin");
        addElement(document, compilerPlugin, "version", "3.14.1");
        Element configuration = addElement(document, compilerPlugin, "configuration", null);
        addElement(document, configuration, "release", "${maven.compiler.release}");

        if (!dependencies.isEmpty() || !localLibraries.isEmpty()) {
            Element dependencyList = addElement(document, project, "dependencies", null);
            for (LibraryCoordinate coordinate : dependencies) {
                String version = versionFor(catalog, coordinate);
                Element dependency = addElement(document, dependencyList, "dependency", null);
                addElement(document, dependency, "groupId", coordinate.groupId());
                addElement(document, dependency, "artifactId", coordinate.artifactId());
                addElement(document, dependency, "version", version);
            }
            for (String libraryPath : localLibraries) {
                String fileName = Path.of(libraryPath).getFileName().toString();
                String artifactIdLocal = sanitizeArtifactId(fileName.substring(0, fileName.length() - 4));
                Element dependency = addElement(document, dependencyList, "dependency", null);
                addElement(document, dependency, "groupId", "local.recovered");
                addElement(document, dependency, "artifactId", artifactIdLocal);
                addElement(document, dependency, "version", "1.0.0");
                addElement(document, dependency, "scope", "system");
                addElement(document, dependency, "systemPath", "${project.basedir}/" + libraryPath);
            }
        }

        try (var output = Files.newOutputStream(pomFile)) {
            var transformerFactory = TransformerFactory.newInstance();
            transformerFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            var transformer = transformerFactory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4");
            transformer.transform(new DOMSource(document), new StreamResult(output));
        }
    }

    private static Element addElement(Document document, Element parent, String name, String value) {
        Element child = document.createElementNS(POM_NAMESPACE, name);
        if (value != null) {
            child.setTextContent(value);
        }
        parent.appendChild(child);
        return child;
    }

    private static String versionFor(List<LibraryCatalogEntry> catalog, LibraryCoordinate coordinate) {
        return catalog.stream()
                .filter(entry -> entry.artifactPresence() == ArtifactPresence.FOUND
                        && coordinate.groupId().equals(entry.groupId())
                        && coordinate.artifactId().equals(entry.artifactId()))
                .map(LibraryCatalogEntry::version)
                .filter(MavenPomGenerator::hasText)
                .findFirst()
                .orElseThrow();
    }

    private static String projectGroupId(JarMetadata metadata) {
        return metadata != null && hasText(metadata.groupId())
                ? metadata.groupId() : "tr.ibb.phoenix.recovered";
    }

    private static String projectArtifactId(JarMetadata metadata) {
        if (metadata != null && hasText(metadata.artifactId())) {
            return sanitizeArtifactId(metadata.artifactId());
        }
        String jarName = metadata == null ? "recovered-project" : metadata.jarName();
        String baseName = hasText(jarName) && jarName.endsWith(".jar")
                ? jarName.substring(0, jarName.length() - 4) : jarName;
        return sanitizeArtifactId(hasText(baseName) ? baseName : "recovered-project");
    }

    private static String projectVersion(JarMetadata metadata) {
        return metadata != null && hasText(metadata.version())
                ? metadata.version() : "1.0.0-SNAPSHOT";
    }

    private static String sanitizeArtifactId(String artifactId) {
        String sanitized = artifactId.trim().toLowerCase().replaceAll("[^a-z0-9._-]+", "-");
        return sanitized.isBlank() ? "recovered-project" : sanitized;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
