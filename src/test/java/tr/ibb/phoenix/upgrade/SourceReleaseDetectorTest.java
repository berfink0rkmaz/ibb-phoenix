package tr.ibb.phoenix.upgrade;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceReleaseDetectorTest {
    @TempDir
    Path project;

    @Test
    void readsJava8FromSourceAndTarget() throws Exception {
        pom(project, properties("<maven.compiler.source>1.8</maven.compiler.source>"
                + "<maven.compiler.target>1.8</maven.compiler.target>"));

        assertFound(8, "pom.xml, maven.compiler.target", SourceReleaseDetector.detect(project));
    }

    @Test
    void readsJava11FromJavaVersion() throws Exception {
        pom(project, properties("<java.version>11</java.version>"));

        assertFound(11, "pom.xml, java.version", SourceReleaseDetector.detect(project));
    }

    @Test
    void releaseWinsOverTheOtherProperties() throws Exception {
        pom(project, properties("<java.version>11</java.version>"
                + "<maven.compiler.release>17</maven.compiler.release>"));

        assertFound(17, "pom.xml, maven.compiler.release", SourceReleaseDetector.detect(project));
    }

    @Test
    void readsJava21FromTheCompilerPlugin() throws Exception {
        pom(project, "<properties><jdk>21</jdk></properties><build><plugins><plugin>"
                + "<artifactId>maven-compiler-plugin</artifactId>"
                + "<configuration><release>${jdk}</release></configuration>"
                + "</plugin></plugins></build>");

        assertFound(21, "pom.xml, maven-compiler-plugin release", SourceReleaseDetector.detect(project));
    }

    @Test
    void readsTheParentPomInsideTheProject() throws Exception {
        pom(project, "<parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>"
                + "<relativePath>parent/pom.xml</relativePath></parent>");
        pom(Files.createDirectories(project.resolve("parent")), properties("<java.version>17</java.version>"));

        assertFound(17, "parent pom.xml, java.version", SourceReleaseDetector.detect(project));
    }

    @Test
    void resolvesOwnValueWithParentProperties() throws Exception {
        pom(project, "<parent><groupId>g</groupId><artifactId>parent</artifactId><version>1</version>"
                + "<relativePath>parent</relativePath></parent>"
                + properties("<maven.compiler.release>${jdk.version}</maven.compiler.release>"));
        pom(Files.createDirectories(project.resolve("parent")), properties("<jdk.version>21</jdk.version>"));

        assertFound(21, "pom.xml, maven.compiler.release", SourceReleaseDetector.detect(project));
    }

    @Test
    void explainsAnUnresolvedValue() throws Exception {
        pom(project, properties("<maven.compiler.release>${jdk.version}</maven.compiler.release>"));

        SourceRelease source = SourceReleaseDetector.detect(project);

        assertNull(source.release());
        assertFalse(source.supported());
        assertTrue(source.message().startsWith("pom.xml'deki maven.compiler.release değeri çözülemedi"),
                source.message());
    }

    @Test
    void explainsAParentOutsideTheProject() throws Exception {
        pom(project, "<parent><groupId>org.springframework.boot</groupId>"
                + "<artifactId>spring-boot-starter-parent</artifactId><version>3.5.0</version></parent>");

        SourceRelease source = SourceReleaseDetector.detect(project);

        assertNull(source.release());
        assertTrue(source.message().contains("parent pom projenin içinde olmadığı için okunamadı"), source.message());
    }

    @Test
    void explainsAMissingValueAndMissingPom() throws Exception {
        assertEquals("pom.xml bulunamadı", SourceReleaseDetector.detect(project).message());

        pom(project, "");
        SourceRelease source = SourceReleaseDetector.detect(project);
        assertNull(source.release());
        assertNull(source.origin());
        assertEquals("Java sürümü pom.xml'de belirtilmemiş", source.message());

        Files.writeString(project.resolve("pom.xml"), "<project>");
        assertEquals("pom.xml okunamadı (geçerli bir XML değil)", SourceReleaseDetector.detect(project).message());
    }

    @Test
    void keepsReleasesOutsideTheListButMarksThemUnsupported() throws Exception {
        pom(project, properties("<maven.compiler.source>1.6</maven.compiler.source>"));
        SourceRelease old = SourceReleaseDetector.detect(project);
        assertEquals(6, old.release());
        assertFalse(old.supported());

        pom(project, properties("<java.version>15</java.version>"));
        SourceRelease between = SourceReleaseDetector.detect(project);
        assertEquals(15, between.release());
        assertFalse(between.supported());
    }

    private static void assertFound(int release, String origin, SourceRelease source) {
        assertEquals(release, source.release());
        assertEquals(origin, source.origin());
        assertNull(source.message());
        assertTrue(source.supported());
    }

    private static String properties(String content) {
        return "<properties>" + content + "</properties>";
    }

    private static void pom(Path folder, String content) throws Exception {
        Files.writeString(folder.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion><groupId>g</groupId><artifactId>a</artifactId>"
                + "<version>1</version>" + content + "</project>");
    }
}
