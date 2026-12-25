package tr.ibb.phoenix.analysis;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdkLocatorTest {
    @TempDir
    Path temporaryDirectory;

    /** A folder that looks like a JDK: a release file and bin/javac. */
    static Path fakeJdk(Path home, String javaVersion) throws Exception {
        Files.createDirectories(home.resolve("bin"));
        Files.writeString(home.resolve("bin/javac"), "");
        Files.writeString(home.resolve("release"), "IMPLEMENTOR=\"Test\"\nJAVA_VERSION=\"" + javaVersion + "\"\n");
        return home;
    }

    @Test
    void picksTheJdkWithThePomsJavaVersionWhateverTheFolderIsCalled() throws Exception {
        Path jdks = temporaryDirectory.resolve("jdks");
        Path java8 = fakeJdk(jdks.resolve("zulu-8.jdk/Contents/Home"), "1.8.0_504");
        Path java17 = fakeJdk(jdks.resolve("corretto-17.0.12/Contents/Home"), "17.0.12");
        fakeJdk(jdks.resolve("ms-21.0.12.1/Contents/Home"), "21.0.12.1");
        JdkLocator locator = new JdkLocator(jdks.toString(), ownJdk(), 21);

        assertEquals(java8, locator.select(8).javaHome());
        assertEquals(java17, locator.select(17).javaHome());
        assertTrue(locator.select(17).description().startsWith("Java 17 (pom: Java 17, "));
    }

    @Test
    void usesTheNextNewerJdkWhenTheExactOneIsMissing() throws Exception {
        Path jdks = temporaryDirectory.resolve("jdks");
        fakeJdk(jdks.resolve("jdk-8"), "1.8.0_504");
        Path java17 = fakeJdk(jdks.resolve("jdk-17"), "17.0.12");
        fakeJdk(jdks.resolve("jdk-21"), "21.0.5");

        BuildJdk choice = new JdkLocator(jdks.toString(), ownJdk(), 21).select(11);

        assertEquals(java17, choice.javaHome());
        assertTrue(choice.description().contains("Java 11 JDK'sı yok, bir üst sürüm kullanıldı"),
                choice.description());
    }

    @Test
    void fallsBackToTheToolsOwnJdkWithAReason() throws Exception {
        Path own = ownJdk();
        Path jdks = temporaryDirectory.resolve("jdks");
        fakeJdk(jdks.resolve("jdk-17"), "17.0.12");

        BuildJdk tooNew = new JdkLocator(jdks.toString(), own, 21).select(25);
        BuildJdk noSetting = new JdkLocator("", own, 21).select(17);

        assertEquals(own, tooNew.javaHome());
        assertTrue(tooNew.description().contains("Java 25 veya daha yeni bir JDK yok"), tooNew.description());
        assertTrue(tooNew.description().contains("derleme başarısız olabilir"), tooNew.description());
        assertEquals(own, noSetting.javaHome());
        assertTrue(noSetting.description().contains("phoenix.jdks.dir ayarlı değil"), noSetting.description());
    }

    @Test
    void keepsTheUsersJavaHomeWhenNothingFitsAndTheToolHasNoJavac() throws Exception {
        Path jre = Files.createDirectories(temporaryDirectory.resolve("jre/bin"));
        Map<String, String> environment = new HashMap<>(Map.of("JAVA_HOME", "/opt/jdk-17"));

        BuildJdk choice = new JdkLocator("", jre.getParent(), 21).select(17);
        choice.applyTo(environment);

        assertNull(choice.javaHome());
        assertEquals("/opt/jdk-17", environment.get("JAVA_HOME"));
    }

    @Test
    void ignoresFoldersThatAreNotJdks() throws Exception {
        Path jdks = temporaryDirectory.resolve("jdks");
        Files.createDirectories(jdks.resolve("notes"));
        Files.writeString(jdks.resolve("readme.txt"), "x");
        Path noJavac = Files.createDirectories(jdks.resolve("jre-17"));
        Files.writeString(noJavac.resolve("release"), "JAVA_VERSION=\"17.0.1\"\n");

        assertTrue(new JdkLocator(jdks.toString(), ownJdk(), 21).installed().isEmpty());
    }

    @Test
    void readsFeatureVersions() {
        assertEquals(8, JdkLocator.featureVersion("1.8.0_504"));
        assertEquals(17, JdkLocator.featureVersion("17.0.12"));
        assertEquals(21, JdkLocator.featureVersion("21.0.12.1"));
        assertEquals(25, JdkLocator.featureVersion("25"));
        assertEquals(26, JdkLocator.featureVersion("26-ea"));
        assertNull(JdkLocator.featureVersion("unknown"));
    }

    @Test
    void doesNotUseJdk8WhenThePomCompilesWithTheReleaseOption() throws Exception {
        Path jdks = temporaryDirectory.resolve("jdks");
        Path java8 = fakeJdk(jdks.resolve("jdk-8"), "1.8.0_504");
        Path java17 = fakeJdk(jdks.resolve("jdk-17"), "17.0.12");
        Path withRelease = Files.createDirectories(temporaryDirectory.resolve("p1"));
        Files.writeString(withRelease.resolve("pom.xml"),
                "<project><properties><maven.compiler.release>8</maven.compiler.release></properties></project>");
        Path withSourceTarget = Files.createDirectories(temporaryDirectory.resolve("p2"));
        Files.writeString(withSourceTarget.resolve("pom.xml"),
                "<project><properties><java.version>1.8</java.version></properties></project>");
        JdkLocator locator = new JdkLocator(jdks.toString(), ownJdk(), 21);

        BuildJdk release = locator.select(8, withRelease);

        assertEquals(java17, release.javaHome());
        assertTrue(release.description().contains("JDK 8'in javac'ı bu seçeneği tanımıyor"), release.description());
        assertEquals(java8, locator.select(8, withSourceTarget).javaHome());
    }

    private Path ownJdk() throws Exception {
        return fakeJdk(temporaryDirectory.resolve("own-jdk"), "21.0.5");
    }
}
