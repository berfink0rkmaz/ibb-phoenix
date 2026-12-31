package tr.ibb.phoenix.upgrade;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UpgradeJobTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-29T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void goesFromNoneThroughRunningToReady() {
        UpgradeJob job = new UpgradeJob("id", "demo.zip", null, Path.of("/work/upgrade-id"), clock);
        assertEquals(UpgradeState.NONE, job.state());
        assertNull(job.sourceJavaVersion());
        assertNull(job.targetJavaVersion());
        assertEquals(Path.of("/work/upgrade-id/before"), job.beforeDirectory());
        assertEquals(Path.of("/work/upgrade-id/after"), job.afterDirectory());

        job.start(8, 21);
        assertEquals(UpgradeState.RUNNING, job.state());
        assertEquals(8, job.sourceJavaVersion());
        assertEquals(21, job.targetJavaVersion());
        assertNull(job.finishedAt());

        job.succeed();
        assertEquals(UpgradeState.READY, job.state());
        assertEquals(clock.instant(), job.finishedAt());
    }

    @Test
    void keepsTheErrorOfAFailedConversion() {
        UpgradeJob job = new UpgradeJob("id", "demo.zip", "recovery-1", Path.of("/w"), clock);
        job.start(11, 8);
        job.fail("Maven derlemesi başarısız");

        assertEquals(UpgradeState.FAILED, job.state());
        assertEquals("Maven derlemesi başarısız", job.error());
        assertEquals("recovery-1", job.recoveryJobId());
    }

    @Test
    void rejectsStepsOutOfOrder() {
        UpgradeJob job = new UpgradeJob("id", "demo.zip", null, Path.of("/w"), clock);
        assertThrows(IllegalStateException.class, job::succeed);
        assertThrows(IllegalStateException.class, () -> job.fail("x"));

        job.start(8, 17);
        assertThrows(IllegalStateException.class, () -> job.start(8, 21), "a job is converted only once");
        job.succeed();
        assertThrows(IllegalStateException.class, () -> job.fail("x"));
    }
}
