package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/** Writes project-local Maven settings that route dependency requests through JFrog. */
@Component
public class MavenSettingsWriter {
    private final URI repositoryBaseUri;
    private final String localRepository;

    // Production uses the institution's Artifactory; the local integration test overrides this URL.
    public MavenSettingsWriter(
            @Value("${phoenix.artifactory.base-url:http://sdlc2:8282/artifactory/repo}") URI repositoryBaseUri,
            @Value("${phoenix.maven.local-repository:}") String localRepository) {
        this.repositoryBaseUri = repositoryBaseUri;
        this.localRepository = localRepository;
    }

    /** Creates settings.xml and Maven's project-local config that selects it automatically. */
    public void write(Path projectDirectory) throws IOException {
        Path projectRoot = projectDirectory.toAbsolutePath().normalize();
        Path mavenDirectory = projectRoot.resolve(".mvn");
        Files.createDirectories(mavenDirectory);

        String repositoryUrl = xmlEscape(repositoryBaseUri.toString());
        String settings = """
                <?xml version="1.0" encoding="UTF-8"?>
                <settings xmlns="http://maven.apache.org/SETTINGS/1.2.0"
                          xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                          xsi:schemaLocation="http://maven.apache.org/SETTINGS/1.2.0 https://maven.apache.org/xsd/settings-1.2.0.xsd">
                    <mirrors>
                        <mirror>
                            <id>ibb-phoenix-artifactory</id>
                            <name>İBB Phoenix Artifactory</name>
                            <url>%s</url>
                            <mirrorOf>*</mirrorOf>
                        </mirror>
                    </mirrors>
                </settings>
                """.formatted(repositoryUrl);
        Files.writeString(projectRoot.resolve("settings.xml"), settings);
        String mavenConfig = "-s\nsettings.xml\n";
        if (!localRepository.isBlank()) {
            mavenConfig += "-Dmaven.repo.local=" + localRepository + "\n";
        }
        Files.writeString(mavenDirectory.resolve("maven.config"), mavenConfig);
    }

    private static String xmlEscape(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
