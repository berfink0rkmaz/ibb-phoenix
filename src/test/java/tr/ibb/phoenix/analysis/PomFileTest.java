package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PomFileTest {
    @Test
    void readsParentPropertiesDependenciesAndManagedDependencies() throws Exception {
        PomFile pom = PomFile.parse("""
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <parent>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-starter-parent</artifactId>
                        <version>2.7.18</version>
                    </parent>
                    <artifactId>app</artifactId>
                    <properties><guava.version>31.1-jre</guava.version></properties>
                    <dependencies>
                        <dependency>
                            <groupId>com.google.guava</groupId>
                            <artifactId>guava</artifactId>
                            <version>${guava.version}</version>
                        </dependency>
                    </dependencies>
                    <dependencyManagement><dependencies>
                        <dependency>
                            <groupId>com.example</groupId><artifactId>platform-bom</artifactId>
                            <version>1.0</version><type>pom</type><scope>import</scope>
                        </dependency>
                    </dependencies></dependencyManagement>
                    <build><plugins><plugin>
                        <groupId>org.apache.maven.plugins</groupId><artifactId>maven-jar-plugin</artifactId>
                        <version>3.0</version>
                    </plugin></plugins></build>
                </project>
                """.getBytes(StandardCharsets.UTF_8));

        assertEquals("org.springframework.boot:spring-boot-starter-parent:2.7.18", pom.parent().gav());
        assertEquals(1, pom.dependencies().size(), "plugins are not dependencies");
        Map<String, String> properties = pom.effectiveProperties(Map.of());
        assertEquals("31.1-jre", PomFile.resolve(pom.dependencies().getFirst().version(), properties));
        assertEquals("2.7.18", properties.get("project.version"), "the version is inherited from the parent");
        assertTrue(pom.managedDependencies().getFirst().isBomImport());
    }

    @Test
    void resolvesNestedPropertiesAndRefusesHalfResolvedValues() {
        Map<String, String> properties = Map.of("a", "${b}.1", "b", "2");

        assertEquals("2.1", PomFile.resolve("${a}", properties));
        assertEquals("2.1-x", PomFile.resolve("${a}-x", properties));
        assertNull(PomFile.resolve("${missing}", properties));
        assertNull(PomFile.resolve("${a}-${missing}", properties));
        assertNull(PomFile.resolve(null, properties));
    }

    @Test
    void refusesDoctypeDeclarations() {
        byte[] withEntity = """
                <?xml version="1.0"?>
                <!DOCTYPE project [<!ENTITY secret SYSTEM "file:///etc/passwd">]>
                <project><artifactId>&secret;</artifactId></project>
                """.getBytes(StandardCharsets.UTF_8);

        assertThrows(IOException.class, () -> PomFile.parse(withEntity));
    }
}
