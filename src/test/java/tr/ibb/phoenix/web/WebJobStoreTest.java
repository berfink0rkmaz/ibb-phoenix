package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebJobStoreTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void listsNewestFirstAndKeepsRunningJobs() throws Exception {
        WebJobStore store = new WebJobStore(temporaryDirectory, Duration.ofHours(1), Clock.systemUTC(), false);
        WebJob older = job(store, "a", Instant.now().minusSeconds(60));
        WebJob newer = job(store, "b", Instant.now());

        assertEquals(List.of(newer, older), store.recent());
        assertTrue(store.find("a").isPresent());
        assertFalse(store.find("missing").isPresent());
        assertFalse(store.find(null).isPresent());
    }

    @Test
    void deletesFinishedJobsAndFoldersAfterRetention() throws Exception {
        MutableClock clock = new MutableClock(Instant.now());
        WebJobStore store = new WebJobStore(temporaryDirectory.resolve("jobs"), Duration.ofHours(1), clock, false);
        WebJob finished = job(store, "done", clock.instant());
        finished.succeed(null);
        WebJob running = job(store, "running", clock.instant());
        Files.writeString(finished.workDirectory().resolve("file.txt"), "x");

        store.removeExpired();
        assertEquals(2, store.recent().size(), "nothing expires within the hour");

        // Two hours later: the finished job is gone with its folder, the running one stays.
        clock.now = clock.now.plus(Duration.ofHours(2));
        assertEquals(List.of(running), store.recent());
        store.removeExpired();

        assertFalse(Files.exists(finished.workDirectory()));
        assertTrue(Files.exists(running.workDirectory()));
        assertFalse(store.find("done").isPresent());
        assertTrue(store.find("running").isPresent());
    }

    @Test
    void deletesFoldersLeftByAnEarlierRun() throws Exception {
        Path root = Files.createDirectories(temporaryDirectory.resolve("jobs"));
        Path stale = Files.createDirectory(root.resolve("job-old"));
        Files.setLastModifiedTime(stale, java.nio.file.attribute.FileTime.from(Instant.now().minus(Duration.ofHours(3))));
        Path fresh = Files.createDirectory(root.resolve("job-new"));

        new WebJobStore(root, Duration.ofHours(1), Clock.systemUTC(), false);

        assertFalse(Files.exists(stale));
        assertTrue(Files.exists(fresh));
    }

    private static WebJob job(WebJobStore store, String id, Instant createdAt) throws Exception {
        WebJob job = new WebJob(id, id + ".jar", 1, "00", WebJobProfile.FULL, "CFR", store.newWorkDirectory(), createdAt);
        store.add(job);
        return job;
    }

    private static final class MutableClock extends Clock {
        private Instant now;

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
