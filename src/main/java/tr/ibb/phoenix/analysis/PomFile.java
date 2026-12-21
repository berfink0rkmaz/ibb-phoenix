package tr.ibb.phoenix.analysis;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The parts of a Maven pom.xml that are needed to find dependency versions. Values are kept as
 * written, for example {@code ${jackson.version}}; {@link #resolve(String, Map)} replaces them.
 */
record PomFile(
        String groupId,
        String artifactId,
        String version,
        VersionedCoordinate parent,
        Map<String, String> properties,
        List<Dependency> dependencies,
        List<Dependency> managedDependencies) {

    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]+)}");
    private static final int MAX_PROPERTY_DEPTH = 10;

    PomFile {
        properties = Map.copyOf(properties);
        dependencies = List.copyOf(dependencies);
        managedDependencies = List.copyOf(managedDependencies);
    }

    /** One {@code <dependency>} element; version, type and scope may be null. */
    record Dependency(String groupId, String artifactId, String version, String type, String scope) {
        /** A BOM is brought in with {@code <type>pom</type><scope>import</scope>}. */
        boolean isBomImport() {
            return "pom".equals(type) && "import".equals(scope);
        }
    }

    /** Parses pom.xml bytes. External entities and DOCTYPEs are refused, since the file is untrusted. */
    static PomFile parse(byte[] bytes) throws IOException {
        Document document;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        } catch (Exception exception) {
            throw new IOException("Could not parse pom.xml: " + exception.getMessage(), exception);
        }
        Element project = document.getDocumentElement();
        if (project == null || !"project".equals(localName(project))) {
            throw new IOException("Not a Maven pom.xml: the root element is not <project>");
        }

        VersionedCoordinate parent = null;
        Element parentElement = child(project, "parent");
        if (parentElement != null) {
            parent = new VersionedCoordinate(
                    text(parentElement, "groupId"), text(parentElement, "artifactId"), text(parentElement, "version"));
        }

        Map<String, String> properties = new LinkedHashMap<>();
        Element propertiesElement = child(project, "properties");
        if (propertiesElement != null) {
            for (Element property : children(propertiesElement)) {
                properties.put(localName(property), property.getTextContent().trim());
            }
        }

        List<Dependency> dependencies = dependencies(child(project, "dependencies"));
        Element management = child(project, "dependencyManagement");
        List<Dependency> managed = dependencies(management == null ? null : child(management, "dependencies"));

        return new PomFile(text(project, "groupId"), text(project, "artifactId"), text(project, "version"),
                parent, properties, dependencies, managed);
    }

    /**
     * The properties that {@code ${...}} values in this pom can use: the given inherited ones
     * (from parent poms), this pom's own, and the built-in {@code project.*} values.
     */
    Map<String, String> effectiveProperties(Map<String, String> inherited) {
        Map<String, String> values = new LinkedHashMap<>(inherited);
        values.putAll(properties);
        String projectGroupId = groupId != null ? groupId : parent == null ? null : parent.groupId();
        String projectVersion = version != null ? version : parent == null ? null : parent.version();
        putIfText(values, "project.groupId", projectGroupId);
        putIfText(values, "project.artifactId", artifactId);
        putIfText(values, "project.version", projectVersion);
        putIfText(values, "pom.version", projectVersion);
        putIfText(values, "version", projectVersion);
        if (parent != null) {
            putIfText(values, "project.parent.groupId", parent.groupId());
            putIfText(values, "project.parent.version", parent.version());
        }
        return values;
    }

    /**
     * Replaces {@code ${name}} references, also nested ones. Returns null when a reference cannot
     * be resolved, because a half-resolved version is no better than none.
     */
    static String resolve(String value, Map<String, String> properties) {
        if (value == null) {
            return null;
        }
        String current = value.trim();
        for (int depth = 0; depth < MAX_PROPERTY_DEPTH && current.contains("${"); depth++) {
            Matcher matcher = PROPERTY.matcher(current);
            StringBuilder resolved = new StringBuilder();
            while (matcher.find()) {
                String replacement = properties.get(matcher.group(1));
                if (replacement == null) {
                    return null;
                }
                matcher.appendReplacement(resolved, Matcher.quoteReplacement(replacement.trim()));
            }
            matcher.appendTail(resolved);
            current = resolved.toString();
        }
        return current.isEmpty() || current.contains("${") ? null : current;
    }

    private static List<Dependency> dependencies(Element dependenciesElement) {
        List<Dependency> result = new ArrayList<>();
        if (dependenciesElement == null) {
            return result;
        }
        for (Element dependency : children(dependenciesElement)) {
            if ("dependency".equals(localName(dependency))) {
                result.add(new Dependency(text(dependency, "groupId"), text(dependency, "artifactId"),
                        text(dependency, "version"), text(dependency, "type"), text(dependency, "scope")));
            }
        }
        return result;
    }

    private static void putIfText(Map<String, String> values, String key, String value) {
        if (value != null && !value.isBlank()) {
            values.put(key, value);
        }
    }

    /** Direct child only, so that for example {@code <build><plugins>} versions are never read. */
    private static Element child(Element parent, String name) {
        for (Element child : children(parent)) {
            if (name.equals(localName(child))) {
                return child;
            }
        }
        return null;
    }

    private static List<Element> children(Element parent) {
        List<Element> result = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element) {
                result.add(element);
            }
        }
        return result;
    }

    private static String text(Element parent, String name) {
        Element child = child(parent, name);
        if (child == null) {
            return null;
        }
        String value = child.getTextContent().trim();
        return value.isEmpty() ? null : value;
    }

    private static String localName(Node node) {
        return node.getLocalName() != null ? node.getLocalName() : node.getNodeName();
    }
}
