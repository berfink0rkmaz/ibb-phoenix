package tr.ibb.phoenix.upgrade;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpgradeJobStoreTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void copiesTheProjectTwiceWithoutBuildAndIdeFolders() throws Exception {
        Path project = sampleProject();
        UpgradeJobStore store = store(new MutableClock(Instant.now()));

        UpgradeJob job = store.create(project, "demo.zip", null);

        for (Path copy : List.of(job.beforeDirectory(), job.afterDirectory())) {
            assertEquals("<project/>", Files.readString(copy.resolve("pom.xml")));
            assertTrue(Files.exists(copy.resolve("src/main/java/a/App.java")));
            assertTrue(Files.exists(copy.resolve("module/src/main/java/b/B.java")));
            assertFalse(Files.exists(copy.resolve("target")));
            assertFalse(Files.exists(copy.resolve("module/target")), "target is skipped in every module");
            assertFalse(Files.exists(copy.resolve(".git")));
            assertFalse(Files.exists(copy.resolve(".idea")));
        }
        // The two copies are independent: changing after/ leaves before/ as it was.
        Files.writeString(job.afterDirectory().resolve("pom.xml"), "<project>changed</project>");
        assertEquals("<project/>", Files.readString(job.beforeDirectory().resolve("pom.xml")));
        assertEquals(UpgradeState.NONE, job.state());
        assertTrue(store.find(job.id()).isPresent());
        assertFalse(store.find("missing").isPresent());
        assertFalse(store.find(null).isPresent());
    }

    @Test
    void leavesSymbolicLinksOut() throws Exception {
        Path project = sampleProject();
        Path outside = Files.writeString(temporaryDirectory.resolve("secret.txt"), "secret");
        try {
            Files.createSymbolicLink(project.resolve("link.txt"), outside);
        } catch (UnsupportedOperationException | java.io.IOException noLinks) {
            return; // The file system cannot make links (e.g. Windows without rights).
        }
        UpgradeJob job = store(new MutableClock(Instant.now())).create(project, "demo.zip", null);

        assertFalse(Files.exists(job.afterDirectory().resolve("link.txt")));
    }

    @Test
    void rejectsAMissingProjectFolder() throws Exception {
        UpgradeJobStore store = store(new MutableClock(Instant.now()));
        assertThrows(IllegalArgumentException.class,
                () -> store.create(temporaryDirectory.resolve("missing"), "x", null));
    }

    @Test
    void deletesJobsAnHourAfterTheyFinishButNeverWhileRunning() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-29T10:00:00Z"));
        UpgradeJobStore store = store(clock);
        UpgradeJob finished = store.create(sampleProject(), "a.zip", null);
        finished.start(8, 21);
        finished.succeed();
        UpgradeJob running = store.create(sampleProject("p2"), "b.zip", null);
        running.start(11, 17);
        UpgradeJob notStarted = store.create(sampleProject("p3"), "c.zip", null);

        store.removeExpired();
        assertEquals(3, store.recent().size(), "nothing expires within the hour");

        clock.now = clock.now.plus(Duration.ofHours(2));
        store.removeExpired();

        assertEquals(List.of(running), store.recent());
        assertFalse(Files.exists(finished.workDirectory()));
        assertFalse(Files.exists(notStarted.workDirectory()), "a job never started expires from its creation");
        assertTrue(Files.exists(running.workDirectory()));
    }

    @Test
    void deletesFoldersLeftByAnEarlierRun() throws Exception {
        Path root = Files.createDirectories(temporaryDirectory.resolve("jobs"));
        Path old = Files.createDirectories(root.resolve("upgrade-old"));
        Files.setLastModifiedTime(old, FileTime.from(Instant.now().minus(Duration.ofHours(3))));
        Path fresh = Files.createDirectories(root.resolve("upgrade-fresh"));
        Path other = Files.createDirectories(root.resolve("something-else"));
        Files.setLastModifiedTime(other, FileTime.from(Instant.now().minus(Duration.ofHours(3))));

        new UpgradeJobStore(root, Duration.ofHours(1), Clock.systemUTC(), false);

        assertFalse(Files.exists(old));
        assertTrue(Files.exists(fresh));
        assertTrue(Files.exists(other), "only the store's own folders are deleted");
    }

    @Test
    void createsJobFromZipIntoBeforeAndCopiesItToAfter() throws Exception {
        Path zip = temporaryDirectory.resolve("demo.zip");
        ProjectArchiveImporterTest.writeZip(zip, java.nio.charset.StandardCharsets.UTF_8, ProjectArchiveImporterTest.entries(
                "demo-main/pom.xml", "<project/>",
                "demo-main/src/main/java/a/App.java", "class App {}",
                "demo-main/target/app.jar", "x"));
        UpgradeJobStore store = store(new MutableClock(Instant.now()));

        UpgradeJob job = store.createFromZip(zip, "demo.zip");

        for (Path copy : List.of(job.beforeDirectory(), job.afterDirectory())) {
            assertEquals("<project/>", Files.readString(copy.resolve("pom.xml")));
            assertTrue(Files.exists(copy.resolve("src/main/java/a/App.java")));
            assertFalse(Files.exists(copy.resolve("target")));
        }
        assertEquals("demo.zip", job.projectName());
        assertEquals(null, job.recoveryJobId());
        assertEquals(null, job.detectedJavaVersion().release(), "the pom states no Java release");
        assertEquals("Java sürümü pom.xml'de belirtilmemiş", job.detectedJavaVersion().message());
        assertTrue(store.find(job.id()).isPresent());
    }

    @Test
    void removesTheWorkFolderWhenTheZipHasNoProject() throws Exception {
        Path zip = temporaryDirectory.resolve("empty.zip");
        ProjectArchiveImporterTest.writeZip(zip, java.nio.charset.StandardCharsets.UTF_8,
                ProjectArchiveImporterTest.entries("readme.txt", "x"));
        Path root = temporaryDirectory.resolve("store");
        UpgradeJobStore store = new UpgradeJobStore(root, Duration.ofHours(1), Clock.systemUTC(), false);

        assertThrows(IllegalArgumentException.class, () -> store.createFromZip(zip, "empty.zip"));

        try (var folders = Files.list(root)) {
            assertEquals(0, folders.count(), "no upgrade-* folder is left behind");
        }
        assertTrue(store.recent().isEmpty());
    }

    private UpgradeJobStore store(Clock clock) throws Exception {
        return new UpgradeJobStore(temporaryDirectory.resolve("jobs"), Duration.ofHours(1), clock, false);
    }

    private Path sampleProject() throws Exception {
        return sampleProject("project");
    }

    private Path sampleProject(String name) throws Exception {
        Path project = temporaryDirectory.resolve(name);
        write(project.resolve("pom.xml"), "<project/>");
        write(project.resolve("src/main/java/a/App.java"), "class App {}");
        write(project.resolve("module/src/main/java/b/B.java"), "class B {}");
        write(project.resolve("target/classes/a/App.class"), "x");
        write(project.resolve("module/target/b.jar"), "x");
        write(project.resolve(".git/HEAD"), "ref");
        write(project.resolve(".idea/workspace.xml"), "<x/>");
        return project;
    }

    private static void write(Path file, String text) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
