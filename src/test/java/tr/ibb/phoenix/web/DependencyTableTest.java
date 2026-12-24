package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.analysis.ArtifactPresence;
import tr.ibb.phoenix.analysis.LibraryCatalogEntry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DependencyTableTest {
    @TempDir
    Path project;

    @Test
    void sortsEveryLibraryIntoOneFilterGroup() throws Exception {
        Files.writeString(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <dependencies>
                        <dependency>
                            <groupId>org.slf4j</groupId>
                            <artifactId>slf4j-api</artifactId>
                            <version>2.0.17</version>
                        </dependency>
                        <dependency>
                            <groupId>local.recovered</groupId>
                            <artifactId>internal-1.0</artifactId>
                            <version>1.0.0</version>
                            <scope>system</scope>
                            <systemPath>${project.basedir}/lib/internal-1.0.jar</systemPath>
                        </dependency>
                        <dependency>
                            <groupId>local.recovered</groupId>
                            <artifactId>internal-1.0-2</artifactId>
                            <version>1.0.0</version>
                            <scope>system</scope>
                            <systemPath>${project.basedir}/lib/internal-1.0-2.jar</systemPath>
                        </dependency>
                    </dependencies>
                </project>
                """);
        List<LibraryCatalogEntry> catalog = List.of(
                entry("org.slf4j", "slf4j-api", "2.0.17", "BOOT-INF/lib/slf4j-api-2.0.17.jar",
                        ArtifactPresence.FOUND, "pom.properties"),
                entry("org.springframework", "spring-core", "6.2.1", "BOOT-INF/lib/spring-core.jar",
                        ArtifactPresence.FOUND, "BOM org.springframework:spring-framework-bom:6.2.1"),
                entry(null, null, null, "BOOT-INF/lib/internal-1.0.jar", ArtifactPresence.UNKNOWN, null),
                entry(null, null, null, "BOOT-INF/lib/other/internal-1.0.jar", ArtifactPresence.NOT_FOUND, null),
                new LibraryCatalogEntry("com.google.guava", "guava", null, List.of(), List.of("com.google.common"),
                        ArtifactPresence.UNKNOWN, List.of(), "uygulamanın pom.xml'inde yok", null));

        DependencyTable table = DependencyTable.of(catalog, project);

        assertEquals(List.of(DependencyTable.Category.ARTIFACTORY, DependencyTable.Category.BOM_POM,
                        DependencyTable.Category.LIB, DependencyTable.Category.LIB, DependencyTable.Category.UNRESOLVED),
                table.rows().stream().map(DependencyTable.Row::category).toList());
        assertEquals(1, table.counts().get(DependencyTable.Category.ARTIFACTORY));
        assertEquals(2, table.counts().get(DependencyTable.Category.LIB));

        assertEquals("""
                <dependency>
                    <groupId>org.slf4j</groupId>
                    <artifactId>slf4j-api</artifactId>
                    <version>2.0.17</version>
                </dependency>""", table.rows().get(0).dependencyXml());

        // A repeated file name got "-2" in lib/, and the block is the one the generated pom uses.
        DependencyTable.Row second = table.rows().get(3);
        assertEquals("lib/internal-1.0-2.jar", second.libPath());
        assertTrue(second.dependencyXml().contains("<systemPath>${project.basedir}/lib/internal-1.0-2.jar</systemPath>"));
        assertTrue(second.dependencyXml().contains("<scope>system</scope>"));

        DependencyTable.Row guava = table.rows().get(4);
        assertTrue(guava.dependencyXml().contains("sürüm bulunamadı"), "a known coordinate still gets a block to fill in");
        assertNull(guava.libPath());
    }

    @Test
    void worksWithoutAReadablePom() {
        DependencyTable table = DependencyTable.of(List.of(
                entry(null, null, null, "BOOT-INF/lib/x.jar", ArtifactPresence.UNKNOWN, null)), project);

        assertEquals("lib/x.jar", table.rows().getFirst().libPath());
        assertNull(table.rows().getFirst().dependencyXml());
        assertEquals(0, table.counts().get(DependencyTable.Category.UNRESOLVED));
    }

    private static LibraryCatalogEntry entry(String groupId, String artifactId, String version, String jarEntry,
            ArtifactPresence presence, String versionSource) {
        return new LibraryCatalogEntry(groupId, artifactId, version, List.of(jarEntry), List.of(), presence,
                List.of(), null, versionSource);
    }
}
