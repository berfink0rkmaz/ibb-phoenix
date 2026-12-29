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
import java.util.Map;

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

    /** The release pom.xml would use for these classes when the JAR has no pom of its own. */
    static int determineJavaRelease(JarAnalysisReport report) throws IOException {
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

        // Java 8 is written as source/target 1.8: javac 8 does not know --release, so with
        // "release 8" the project could never be compiled with a real JDK 8 (see JdkLocator).
        boolean java8 = javaRelease <= 8;
        Element properties = addElement(document, project, "properties", null);
        if (java8) {
            addElement(document, properties, "maven.compiler.source", "1.8");
            addElement(document, properties, "maven.compiler.target", "1.8");
        } else {
            addElement(document, properties, "maven.compiler.release", Integer.toString(javaRelease));
        }
        addElement(document, properties, "project.build.sourceEncoding", "UTF-8");

        Element build = addElement(document, project, "build", null);
        Element plugins = addElement(document, build, "plugins", null);
        Element compilerPlugin = addElement(document, plugins, "plugin", null);
        addElement(document, compilerPlugin, "groupId", "org.apache.maven.plugins");
        addElement(document, compilerPlugin, "artifactId", "maven-compiler-plugin");
        addElement(document, compilerPlugin, "version", "3.14.1");
        Element configuration = addElement(document, compilerPlugin, "configuration", null);
        if (java8) {
            addElement(document, configuration, "source", "${maven.compiler.source}");
            addElement(document, configuration, "target", "${maven.compiler.target}");
        } else {
            addElement(document, configuration, "release", "${maven.compiler.release}");
        }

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


    // ---------- The JAR's original pom.xml ----------

    /** Where the original pom states the Java level; {@code release} is null when it does not. */
    public record DeclaredJavaLevel(Integer release, String declaredIn) {
        static final DeclaredJavaLevel NONE = new DeclaredJavaLevel(null, null);
    }

    /** What {@link #writeOriginal} wrote: the release Maven will use and notes for the report. */
    record OriginalPomResult(Path pomFile, int javaRelease, List<ManualReviewItem> notes) {
        OriginalPomResult {
            notes = List.copyOf(notes);
        }
    }

    /**
     * Writes the JAR's original pom.xml as the project's pom.xml. Its content is kept as it is,
     * including the Java level it declares. Only when the pom declares no Java level at all and has
     * no parent to inherit one from, the release read from the class files is added, because
     * Maven's own default is too old for current JDKs.
     *
     * @param classRelease the Java release the newest class file was compiled for (major - 44)
     */
    public OriginalPomResult writeOriginal(Path projectDirectory, byte[] originalPom, int classRelease)
            throws IOException {
        if (projectDirectory == null || originalPom == null) {
            throw new IllegalArgumentException("Project directory and original pom are required");
        }
        Path projectRoot = projectDirectory.toAbsolutePath().normalize();
        Files.createDirectories(projectRoot);
        Path pomFile = projectRoot.resolve("pom.xml");
        PomFile pom = PomFile.parse(originalPom);
        Document document = parseSecurely(originalPom);
        DeclaredJavaLevel declared = declaredJavaLevel(pom, document);
        int buildRelease = Math.max(MINIMUM_JAVA_RELEASE, classRelease);
        List<ManualReviewItem> notes = new java.util.ArrayList<>();

        if (declared.release() != null) {
            Files.write(pomFile, originalPom);
            if (declared.release() != classRelease) {
                notes.add(new ManualReviewItem("pom.xml", "Orijinal pom Java " + declared.release()
                        + " belirtiyor (" + declared.declaredIn() + ") ancak sınıflar Java " + classRelease
                        + " bytecode ile derlenmiş. pom'daki değer korundu."));
            }
            return new OriginalPomResult(pomFile, declared.release(), notes);
        }
        if (pom.parent() != null || declared.declaredIn() != null) {
            // The level comes from the parent pom or from a property this pom cannot resolve alone.
            Files.write(pomFile, originalPom);
            return new OriginalPomResult(pomFile, buildRelease, notes);
        }
        Element project = document.getDocumentElement();
        Element properties = directChild(project, "properties");
        if (properties == null) {
            properties = insertChild(document, project, "properties", "dependencies", "build");
        }
        appendIndented(document, properties, "maven.compiler.release", Integer.toString(buildRelease), 2);
        writeDocument(document, pomFile);
        notes.add(new ManualReviewItem("pom.xml", "Orijinal pom Java sürümü belirtmiyor; sınıfların bytecode"
                + " sürümüne göre maven.compiler.release=" + buildRelease + " eklendi."));
        return new OriginalPomResult(pomFile, buildRelease, notes);
    }

    /** A library to add to the original pom: a Maven dependency, or a JAR in lib/ when {@code systemPath} is set. */
    record AddedDependency(String groupId, String artifactId, String version, String systemPath) { }

    /**
     * Adds the libraries the original pom does not bring in to its {@code <dependencies>}. The
     * original entries are not touched; the added ones follow a comment that says where they came from.
     */
    public void appendToOriginal(Path pomFile, List<AddedDependency> added) throws IOException {
        if (added.isEmpty()) {
            return;
        }
        Document document = parseSecurely(Files.readAllBytes(pomFile));
        Element project = document.getDocumentElement();
        Element dependencies = directChild(project, "dependencies");
        if (dependencies == null) {
            dependencies = insertChild(document, project, "dependencies", "build");
        }
        String indent = "\n" + "    ".repeat(2);
        dependencies.appendChild(document.createTextNode(indent));
        dependencies.appendChild(document.createComment(
                " İBB-Phoenix: orijinal pom'un getirmediği, JAR'ın kütüphane klasöründen eklenenler "));
        for (AddedDependency library : added) {
            dependencies.appendChild(document.createTextNode(indent));
            Element dependency = createElement(document, project, "dependency");
            dependencies.appendChild(dependency);
            String groupId = library.systemPath() == null ? library.groupId() : "local.recovered";
            appendIndented(document, dependency, "groupId", groupId, 3);
            appendIndented(document, dependency, "artifactId", library.artifactId(), 3);
            appendIndented(document, dependency, "version", library.version(), 3);
            if (library.systemPath() != null) {
                appendIndented(document, dependency, "scope", "system", 3);
                appendIndented(document, dependency, "systemPath", "${project.basedir}/" + library.systemPath(), 3);
            }
        }
        dependencies.appendChild(document.createTextNode("\n    "));
        writeDocument(document, pomFile);
    }

    /** The {@code artifactId} and {@code version} a lib/ JAR gets in pom.xml, from its file name. */
    static AddedDependency localLibrary(String libraryPath) {
        String fileName = Path.of(libraryPath).getFileName().toString();
        return new AddedDependency("local.recovered",
                sanitizeArtifactId(fileName.substring(0, fileName.length() - 4)), "1.0.0", libraryPath);
    }

    /**
     * The Java level a pom states, for other packages (the Java upgrade reads the source release
     * with it). {@code ${...}} values may also use the parent pom's properties.
     *
     * @param parentPom the parent pom.xml, or null when it is not at hand
     */
    public static DeclaredJavaLevel declaredJavaLevel(byte[] pom, byte[] parentPom) throws IOException {
        Map<String, String> inherited = parentPom == null ? Map.of() : PomFile.parse(parentPom).effectiveProperties(Map.of());
        return declaredJavaLevel(PomFile.parse(pom), parseSecurely(pom), inherited);
    }

    /**
     * Where the pom's parent is, as {@code <relativePath>} says: null when the pom has no parent,
     * "" when {@code <relativePath/>} is empty (do not look on disk), and Maven's default
     * {@code ../pom.xml} when it is not given.
     */
    public static String parentRelativePath(byte[] pom) throws IOException {
        Element parent = directChild(parseSecurely(pom).getDocumentElement(), "parent");
        if (parent == null) {
            return null;
        }
        Element relativePath = directChild(parent, "relativePath");
        return relativePath == null ? "../pom.xml" : relativePath.getTextContent().trim();
    }

    /** Java level from the pom's own properties or its maven-compiler-plugin configuration. */
    static DeclaredJavaLevel declaredJavaLevel(PomFile pom, Document document) {
        return declaredJavaLevel(pom, document, Map.of());
    }

    private static DeclaredJavaLevel declaredJavaLevel(PomFile pom, Document document, Map<String, String> inherited) {
        Map<String, String> properties = pom.effectiveProperties(inherited);
        for (String property : List.of("maven.compiler.release", "java.version",
                "maven.compiler.target", "maven.compiler.source")) {
            if (pom.properties().containsKey(property)) {
                Integer release = javaRelease(PomFile.resolve(pom.properties().get(property), properties));
                return new DeclaredJavaLevel(release, property);
            }
        }
        Element build = directChild(document.getDocumentElement(), "build");
        Element plugins = build == null ? null : directChild(build, "plugins");
        if (plugins != null) {
            for (Element plugin : directChildren(plugins)) {
                if (!"maven-compiler-plugin".equals(childText(plugin, "artifactId"))) {
                    continue;
                }
                Element configuration = directChild(plugin, "configuration");
                for (String name : List.of("release", "target", "source")) {
                    String value = configuration == null ? null : childText(configuration, name);
                    if (value != null) {
                        return new DeclaredJavaLevel(
                                javaRelease(PomFile.resolve(value, properties)), "maven-compiler-plugin " + name);
                    }
                }
            }
        }
        return DeclaredJavaLevel.NONE;
    }

    /** "1.8" → 8, "17" → 17; null for anything else. */
    static Integer javaRelease(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("1.")) {
            trimmed = trimmed.substring(2);
        }
        return trimmed.matches("\\d{1,2}") ? Integer.valueOf(trimmed) : null;
    }

    /** Parses untrusted pom bytes: no DOCTYPE, no external entities. */
    private static Document parseSecurely(byte[] bytes) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(bytes));
        } catch (Exception exception) {
            throw new IOException("Could not parse the original pom.xml: " + exception.getMessage(), exception);
        }
    }

    /** Writes the document without re-indenting it, so the original layout stays as it was. */
    private static void writeDocument(Document document, Path pomFile) throws IOException {
        try (var output = Files.newOutputStream(pomFile)) {
            var transformerFactory = TransformerFactory.newInstance();
            transformerFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            var transformer = transformerFactory.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.setOutputProperty(OutputKeys.STANDALONE, "no");
            transformer.transform(new DOMSource(document), new StreamResult(output));
        } catch (IOException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IOException("Could not write pom.xml", exception);
        }
    }

    /** An element in the pom's own namespace (or none, when the original has none). */
    private static Element createElement(Document document, Element project, String name) {
        return project.getNamespaceURI() == null
                ? document.createElement(name)
                : document.createElementNS(project.getNamespaceURI(), name);
    }

    private static void appendIndented(Document document, Element parent, String name, String value, int depth) {
        if (!parent.hasChildNodes() || parent.getLastChild().getNodeType() != org.w3c.dom.Node.TEXT_NODE) {
            parent.appendChild(document.createTextNode("\n" + "    ".repeat(depth)));
        } else {
            parent.getLastChild().setTextContent("\n" + "    ".repeat(depth));
        }
        Element child = createElement(document, document.getDocumentElement(), name);
        child.setTextContent(value);
        parent.appendChild(child);
        parent.appendChild(document.createTextNode("\n" + "    ".repeat(depth - 1)));
    }

    /** Adds an empty child to {@code <project>} before the first of {@code before} that exists. */
    private static Element insertChild(Document document, Element project, String name, String... before) {
        Element child = createElement(document, project, name);
        org.w3c.dom.Node reference = null;
        for (String candidate : before) {
            reference = directChild(project, candidate);
            if (reference != null) {
                break;
            }
        }
        if (reference == null) {
            project.appendChild(document.createTextNode("\n    "));
            project.appendChild(child);
            project.appendChild(document.createTextNode("\n"));
        } else {
            project.insertBefore(child, reference);
            project.insertBefore(document.createTextNode("\n\n    "), reference);
        }
        return child;
    }

    private static Element directChild(Element parent, String name) {
        for (Element child : directChildren(parent)) {
            if (name.equals(child.getLocalName() != null ? child.getLocalName() : child.getNodeName())) {
                return child;
            }
        }
        return null;
    }

    private static List<Element> directChildren(Element parent) {
        List<Element> children = new java.util.ArrayList<>();
        for (org.w3c.dom.Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) {
                children.add(element);
            }
        }
        return children;
    }

    private static String childText(Element parent, String name) {
        Element child = directChild(parent, name);
        if (child == null) {
            return null;
        }
        String value = child.getTextContent().trim();
        return value.isEmpty() ? null : value;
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
