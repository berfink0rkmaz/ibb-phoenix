package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tr.ibb.phoenix.upgrade.SourceRelease;
import tr.ibb.phoenix.upgrade.UpgradeJob;
import tr.ibb.phoenix.upgrade.UpgradeJobStore;
import tr.ibb.phoenix.upgrade.UpgradeState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PhoenixUpgradeController.class)
class PhoenixUpgradeControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private UpgradeJobStore upgradeJobs;

    @MockitoBean
    private WebJobStore recoveryJobs;

    @TempDir
    Path temporaryDirectory;

    @Test
    void startsJobFromUploadedZipAndDeletesTheUpload() throws Exception {
        UpgradeJob job = upgradeJob("up-1", "demo.zip", null);
        AtomicReference<Path> upload = new AtomicReference<>();
        when(upgradeJobs.createFromZip(any(), eq("demo.zip"))).thenAnswer(call -> {
            Path file = call.getArgument(0);
            assertTrue(Files.exists(file), "the ZIP is on disk while the job is created");
            upload.set(file);
            return job;
        });

        mockMvc.perform(multipart("/web/upgrade")
                        .file(new MockMultipartFile("file", "demo.zip", "application/zip", new byte[] {1, 2})))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("up-1"))
                .andExpect(jsonPath("$.projectName").value("demo.zip"))
                .andExpect(jsonPath("$.recoveryJobId").doesNotExist())
                .andExpect(jsonPath("$.state").value("NONE"))
                .andExpect(jsonPath("$.sourceRelease").value(17))
                .andExpect(jsonPath("$.sourceOrigin").value("pom.xml, maven.compiler.release"))
                .andExpect(jsonPath("$.supported").value(true));
        assertFalse(Files.exists(upload.get()), "the uploaded ZIP is not kept");
    }

    @Test
    void refusesEmptyAndNonZipFiles() throws Exception {
        mockMvc.perform(multipart("/web/upgrade")
                        .file(new MockMultipartFile("file", "demo.zip", "application/zip", new byte[0])))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Yüklenen dosya boş"));
        mockMvc.perform(multipart("/web/upgrade")
                        .file(new MockMultipartFile("file", "app.jar", "application/java-archive", new byte[] {1})))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Yalnızca .zip dosyası yüklenebilir"));
        verify(upgradeJobs, never()).createFromZip(any(), any());
    }

    @Test
    void passesZipProblemsOnAsBadRequest() throws Exception {
        when(upgradeJobs.createFromZip(any(), any())).thenThrow(new IllegalArgumentException("Gradle projeleri desteklenmiyor"));

        mockMvc.perform(multipart("/web/upgrade")
                        .file(new MockMultipartFile("file", "app.ZIP", "application/zip", new byte[] {1})))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Gradle projeleri desteklenmiyor"));
    }

    @Test
    void startsJobFromFinishedFullRecovery() throws Exception {
        Path project = Files.createDirectories(temporaryDirectory.resolve("output/app"));
        WebJob recovery = recovery("rec-1", WebJobProfile.FULL);
        recovery.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, project);
        when(recoveryJobs.find("rec-1")).thenReturn(Optional.of(recovery));
        UpgradeJob job = upgradeJob("up-2", "app.jar", "rec-1");
        when(upgradeJobs.create(project, "app.jar", "rec-1")).thenReturn(job);

        mockMvc.perform(post("/web/upgrade/from-recovery/rec-1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("up-2"))
                .andExpect(jsonPath("$.projectName").value("app.jar"))
                .andExpect(jsonPath("$.recoveryJobId").value("rec-1"));
    }

    @Test
    void answersNotFoundForUnknownRecovery() throws Exception {
        when(recoveryJobs.find("missing")).thenReturn(Optional.empty());

        mockMvc.perform(post("/web/upgrade/from-recovery/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Kurtarma işi bulunamadı veya süresi doldu"));
    }

    @Test
    void answersConflictForRecoveryThatCannotBeUpgraded() throws Exception {
        WebJob running = recovery("rec-2", WebJobProfile.FULL);
        WebJob quick = recovery("rec-3", WebJobProfile.QUICK);
        quick.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null,
                Files.createDirectories(temporaryDirectory.resolve("analysis")));
        when(recoveryJobs.find("rec-2")).thenReturn(Optional.of(running));
        when(recoveryJobs.find("rec-3")).thenReturn(Optional.of(quick));

        for (String id : new String[] {"rec-2", "rec-3"}) {
            mockMvc.perform(post("/web/upgrade/from-recovery/" + id))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("Bu kurtarma işi yükseltmeye uygun değil")));
        }
        verify(upgradeJobs, never()).create(any(), any(), any());
    }

    @Test
    void returnsTheJobWithItsSourceRelease() throws Exception {
        UpgradeJob job = upgradeJob("up-3", "demo.zip", null);
        when(job.detectedJavaVersion()).thenReturn(new SourceRelease(null, null, "Java sürümü pom.xml'de belirtilmemiş"));
        when(upgradeJobs.find("up-3")).thenReturn(Optional.of(job));
        when(upgradeJobs.find("missing")).thenReturn(Optional.empty());

        mockMvc.perform(get("/web/upgrade/up-3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("up-3"))
                .andExpect(jsonPath("$.sourceRelease").doesNotExist())
                .andExpect(jsonPath("$.sourceMessage").value("Java sürümü pom.xml'de belirtilmemiş"))
                .andExpect(jsonPath("$.supported").value(false));
        mockMvc.perform(get("/web/upgrade/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Dönüşüm işi bulunamadı veya süresi doldu"));
    }

    private WebJob recovery(String id, WebJobProfile profile) {
        return new WebJob(id, "app.jar", 1, "00", profile, "CFR", temporaryDirectory, Instant.now());
    }

    private static UpgradeJob upgradeJob(String id, String projectName, String recoveryJobId) {
        UpgradeJob job = mock(UpgradeJob.class);
        when(job.id()).thenReturn(id);
        when(job.projectName()).thenReturn(projectName);
        when(job.recoveryJobId()).thenReturn(recoveryJobId);
        when(job.state()).thenReturn(UpgradeState.NONE);
        when(job.detectedJavaVersion()).thenReturn(new SourceRelease(17, "pom.xml, maven.compiler.release", null));
        return job;
    }
}
