package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tr.ibb.phoenix.analysis.RecoveryStage;
import tr.ibb.phoenix.web.WebJobViews.JobView;

import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebJobTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void keepsTheNewestLogLinesAndCountsDroppedOnes() {
        WebJob job = job();
        for (int i = 0; i < WebJob.MAX_LOG_LINES + 3; i++) {
            job.log("line " + i);
        }

        JobView view = job.view(true);
        assertEquals(WebJob.MAX_LOG_LINES, view.logs().size());
        assertEquals("line 3", view.logs().getFirst());
        assertEquals(3, view.droppedLogLines());
    }

    @Test
    void failureMarksOnlyTheRunningStage() {
        WebJob job = job();
        job.markRunning();
        job.stageStarted(RecoveryStage.ARCHIVE);
        job.stageFinished(RecoveryStage.ARCHIVE, "ok");
        job.stageStarted(RecoveryStage.ANALYSIS);

        job.fail("bozuk arşiv");

        JobView view = job.view(false);
        assertEquals(WebJob.Status.FAILED, view.status());
        assertEquals(WebJob.StageStatus.DONE, view.stages().get(0).status());
        assertEquals(WebJob.StageStatus.FAILED, view.stages().get(1).status());
        assertEquals(WebJob.StageStatus.PENDING, view.stages().get(2).status());
        assertTrue(job.finished());
        assertTrue(view.logs().isEmpty(), "logs are only sent when asked for");
    }

    @Test
    void successRateIsRounded() {
        assertEquals(95, new WebJobViews.JobResult(41, 43, "SUCCESS").successRate());
        assertEquals(0, new WebJobViews.JobResult(0, 0, "FAILED").successRate());
    }

    private WebJob job() {
        return new WebJob("id", "app.jar", 1, "00", WebJobProfile.FULL, "CFR", temporaryDirectory, Instant.now());
    }
}
