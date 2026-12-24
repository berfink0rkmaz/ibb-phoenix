package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tr.ibb.phoenix.analysis.RecoveryStage;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PhoenixWebJobController.class)
@org.springframework.context.annotation.Import(SourceCrossReferenceService.class)
class PhoenixWebJobControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private WebJobService jobService;

    @MockitoBean
    private WebJobStore jobStore;

    @MockitoBean
    private DecompilerDiffService diffService;

    @TempDir
    Path temporaryDirectory;

    @Test
    void startsJobAndReturnsItsId() throws Exception {
        WebJob job = job("job-1");
        when(jobService.start(any(), eq(WebJobProfile.QUICK), eq("vineflower"))).thenReturn(job);

        mockMvc.perform(multipart("/web/jobs")
                        .file(new MockMultipartFile("file", "app.jar", "application/java-archive", new byte[] {1}))
                        .param("profile", "QUICK")
                        .param("decompiler", "vineflower"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("job-1"))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.stages.length()").value(6));
    }

    @Test
    void answersBadRequestWithTurkishMessage() throws Exception {
        when(jobService.start(any(), any(), any()))
                .thenThrow(new InvalidJobRequestException("Yüklenen dosya geçerli bir JAR değil"));

        mockMvc.perform(multipart("/web/jobs")
                        .file(new MockMultipartFile("file", "notes.jar", "text/plain", "x".getBytes())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Yüklenen dosya geçerli bir JAR değil"));
    }

    @Test
    void streamsSnapshotOfFinishedJobAndCloses() throws Exception {
        WebJob job = job("job-2");
        job.markRunning();
        job.stageStarted(RecoveryStage.ARCHIVE);
        job.log("[INFO] BUILD SUCCESS");
        job.log("[phoenix] 41/43 sınıf derlendi");
        job.succeed(new WebJobViews.JobResult(41, 43, "SUCCESS"));
        when(jobStore.find("job-2")).thenReturn(Optional.of(job));

        MvcResult result = mockMvc.perform(get("/web/jobs/job-2/events"))
                .andExpect(request().asyncStarted())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertTrue(body.contains("event:snapshot"), body);
        assertTrue(body.contains("\"successRate\":95"), body);
        assertTrue(body.contains("[INFO] BUILD SUCCESS"), body);
        assertTrue(body.contains("41/43 sınıf derlendi"), "Turkish text is sent as UTF-8");
        assertTrue(body.contains("Arşiv inceleme"), "Turkish text is sent as UTF-8");
    }

    @Test
    void unknownJobIsNotFound() throws Exception {
        when(jobStore.find("missing")).thenReturn(Optional.empty());

        mockMvc.perform(get("/web/jobs/missing")).andExpect(status().isNotFound());
    }

    @Test
    void downloadsSummaryReportAndProjectZipWithoutTarget() throws Exception {
        Path project = Files.createDirectories(temporaryDirectory.resolve("output/app"));
        Files.writeString(project.resolve("summary-report.md"), "# Derleme özeti\n");
        Files.writeString(project.resolve("pom.xml"), "<project/>");
        Files.createDirectories(project.resolve("target/classes"));
        Files.writeString(project.resolve("target/classes/A.class"), "x");
        WebJob job = job("job-3");
        job.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, project);
        when(jobStore.find("job-3")).thenReturn(Optional.of(job));

        MvcResult report = mockMvc.perform(get("/web/jobs/job-3/report.md"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("app-summary-report.md")))
                .andReturn();
        assertEquals("# Derleme özeti\n", report.getResponse().getContentAsString(StandardCharsets.UTF_8));

        MvcResult zip = mockMvc.perform(get("/web/jobs/job-3/project.zip"))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult done = mockMvc.perform(asyncDispatch(zip))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/zip"))
                .andReturn();
        List<String> entries = new ArrayList<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(done.getResponse().getContentAsByteArray()))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                entries.add(entry.getName());
            }
        }
        assertTrue(entries.contains("app/pom.xml"), entries.toString());
        assertTrue(entries.contains("app/summary-report.md"), entries.toString());
        assertTrue(entries.stream().noneMatch(name -> name.startsWith("app/target")), entries.toString());
    }

    @Test
    void quickScanHasNoReportOrZip() throws Exception {
        WebJob job = new WebJob("job-4", "app.jar", 1, "00", WebJobProfile.QUICK, "CFR", temporaryDirectory, Instant.now());
        job.succeed(null, null, Files.createDirectories(temporaryDirectory.resolve("output/app")));
        when(jobStore.find("job-4")).thenReturn(Optional.of(job));

        mockMvc.perform(get("/web/jobs/job-4/report.md")).andExpect(status().isNotFound());
        mockMvc.perform(get("/web/jobs/job-4/project.zip")).andExpect(status().isNotFound());
    }

    @Test
    void servesCompactTreeWithErrorCountsAndLeavesOutTarget() throws Exception {
        Path project = sampleProject();
        WebJob job = job("job-5");
        job.succeed(new WebJobViews.JobResult(1, 2, "FAILURE"), null, project,
                new FileMarkers(java.util.Map.of("src/main/java/com/acme/Broken.java", 2), java.util.Map.of()));
        when(jobStore.find("job-5")).thenReturn(Optional.of(job));

        mockMvc.perform(get("/web/jobs/job-5/tree"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errors").value(2))
                .andExpect(jsonPath("$.children[*].name").value(org.hamcrest.Matchers.contains(
                        "lib", "src/main/java/com/acme", "pom.xml")))
                .andExpect(jsonPath("$.children[1].errors").value(2))
                .andExpect(jsonPath("$.children[1].children[0].name").value("Broken.java"))
                .andExpect(jsonPath("$.children[1].children[0].errors").value(2))
                .andExpect(jsonPath("$.children[?(@.name == 'target')]").isEmpty());

        mockMvc.perform(get("/web/jobs/job-5/tree").param("compact", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.children[1].name").value("src"))
                .andExpect(jsonPath("$.children[1].children[0].name").value("main"));
    }

    @Test
    void servesProjectFileAsUtf8Text() throws Exception {
        Path project = sampleProject();
        WebJob job = job("job-6");
        job.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, project);
        when(jobStore.find("job-6")).thenReturn(Optional.of(job));

        MvcResult result = mockMvc.perform(get("/web/jobs/job-6/file").param("path", "src/main/java/com/acme/Broken.java"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/plain;charset=UTF-8"))
                .andReturn();
        assertEquals("class Broken { String ş = \"ğ\"; }", result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    @Test
    void refusesPathsOutsideTheProjectBinaryFilesAndTarget() throws Exception {
        Path project = sampleProject();
        Files.writeString(temporaryDirectory.resolve("secret.txt"), "gizli");
        WebJob job = job("job-7");
        job.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, project);
        when(jobStore.find("job-7")).thenReturn(Optional.of(job));

        mockMvc.perform(get("/web/jobs/job-7/file").param("path", "../../secret.txt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("Geçersiz dosya yolu")));
        mockMvc.perform(get("/web/jobs/job-7/file").param("path", temporaryDirectory.resolve("secret.txt").toString()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/web/jobs/job-7/file").param("path", "lib/dep.jar"))
                .andExpect(status().isUnsupportedMediaType());
        mockMvc.perform(get("/web/jobs/job-7/file").param("path", "target/classes/A.class"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/web/jobs/job-7/file").param("path", "src"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/web/jobs/job-7/file").param("path", "src/Missing.java"))
                .andExpect(status().isNotFound());
    }

    @Test
    void quickScanHasNoTreeOrFiles() throws Exception {
        WebJob job = new WebJob("job-8", "app.jar", 1, "00", WebJobProfile.QUICK, "CFR", temporaryDirectory, Instant.now());
        job.succeed(null, null, sampleProject());
        when(jobStore.find("job-8")).thenReturn(Optional.of(job));

        mockMvc.perform(get("/web/jobs/job-8/tree")).andExpect(status().isNotFound());
        mockMvc.perform(get("/web/jobs/job-8/file").param("path", "pom.xml")).andExpect(status().isNotFound());
    }

    @Test
    void servesErrorsOfOneFileAndUsagesOfAClass() throws Exception {
        Path project = sampleProject();
        Files.writeString(project.resolve("src/main/java/com/acme/Broken.java"), "package com.acme;\npublic class Broken { }\n");
        Path web = Files.createDirectories(project.resolve("src/main/java/com/web"));
        Files.writeString(web.resolve("Page.java"),
                "package com.web;\nimport com.acme.Broken;\npublic class Page {\n    private Broken broken;\n}\n");
        WebJob job = job("job-9");
        java.util.List<tr.ibb.phoenix.analysis.MavenCompilationError> errors = java.util.List.of(
                new tr.ibb.phoenix.analysis.MavenCompilationError("src/main/java/com/acme/Broken.java", 7, 3, "cannot find symbol"),
                new tr.ibb.phoenix.analysis.MavenCompilationError("src/main/java/com/acme/Broken.java", 2, null, "';' expected"),
                new tr.ibb.phoenix.analysis.MavenCompilationError("src/main/java/com/web/Page.java", 1, 1, "x"));
        job.succeed(new WebJobViews.JobResult(1, 2, "FAILURE"), null, project, FileMarkers.of(errors, java.util.List.of()));
        when(jobStore.find("job-9")).thenReturn(Optional.of(job));

        mockMvc.perform(get("/web/jobs/job-9/errors").param("path", "src/main/java/com/acme/Broken.java"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].line").value(2))
                .andExpect(jsonPath("$[1].message").value("cannot find symbol"));

        mockMvc.perform(get("/web/jobs/job-9/usages").param("path", "src/main/java/com/acme/Broken.java"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.usages[*].kind").value(org.hamcrest.Matchers.contains("IMPORT", "FIELD")))
                .andExpect(jsonPath("$.usages[1].path").value("src/main/java/com/web/Page.java"))
                .andExpect(jsonPath("$.usages[1].line").value(4));

        mockMvc.perform(get("/web/jobs/job-9/usages").param("path", "../../secret.java"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/web/jobs/job-9/usages").param("path", "pom.xml"))
                .andExpect(status().isNotFound());
    }

    @Test
    void compareEndpointsAnswerNotReadyAndBadPathsClearly() throws Exception {
        WebJob job = job("job-10");
        job.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, sampleProject());
        when(jobStore.find("job-10")).thenReturn(Optional.of(job));
        when(diffService.overview(job)).thenReturn(new DecompilerDiffService.Overview(
                DecompilerDiffService.State.RUNNING, "CFR", "Vineflower", null, List.of()));
        when(diffService.diff(job, "pom.xml")).thenThrow(new IllegalArgumentException("Geçersiz sınıf yolu: pom.xml"));
        when(diffService.swap(job, "src/main/java/A.java", "Vineflower"))
                .thenThrow(new IllegalStateException("Vineflower çıktısı henüz hazır değil"));

        mockMvc.perform(get("/web/jobs/job-10/compare"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("RUNNING"))
                .andExpect(jsonPath("$.alternativeEngine").value("Vineflower"));
        mockMvc.perform(get("/web/jobs/job-10/compare/class").param("path", "pom.xml"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Geçersiz sınıf yolu: pom.xml"));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/web/jobs/job-10/compare/swap")
                        .param("path", "src/main/java/A.java").param("engine", "Vineflower"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Vineflower çıktısı henüz hazır değil"));
    }

    @Test
    void dependenciesEndpointListsTheLibrariesWithTheirGroup() throws Exception {
        WebJob job = job("job-11");
        Path project = sampleProject();
        job.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, project);
        var catalog = List.of(new tr.ibb.phoenix.analysis.LibraryCatalogEntry(
                "org.slf4j", "slf4j-api", "2.0.17", List.of("BOOT-INF/lib/slf4j-api-2.0.17.jar"), List.of("org.slf4j"),
                tr.ibb.phoenix.analysis.ArtifactPresence.FOUND, List.of("https://repo.example/slf4j-api-2.0.17.pom"),
                null, "pom.properties"));
        job.attachRecovery(new tr.ibb.phoenix.analysis.RecoveredProjectResult(project,
                new tr.ibb.phoenix.analysis.JarAnalysisReport(null, List.of(), List.of(), null, catalog),
                null, List.of(), null, null, null));
        when(jobStore.find("job-11")).thenReturn(Optional.of(job));

        mockMvc.perform(get("/web/jobs/job-11/dependencies"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.ARTIFACTORY").value(1))
                .andExpect(jsonPath("$.counts.UNRESOLVED").value(0))
                .andExpect(jsonPath("$.rows[0].category").value("ARTIFACTORY"))
                .andExpect(jsonPath("$.rows[0].versionSource").value("pom.properties"))
                .andExpect(jsonPath("$.rows[0].dependencyXml").value(org.hamcrest.Matchers.containsString(
                        "<artifactId>slf4j-api</artifactId>")));

        mockMvc.perform(get("/web/jobs/job-11/bytecode"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.classes").isArray())
                .andExpect(jsonPath("$.unreadable").isArray())
                .andExpect(jsonPath("$.map.links").isArray());

        WebJob quick = job("job-12");
        quick.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, sampleProject());
        when(jobStore.find("job-12")).thenReturn(Optional.of(quick));
        mockMvc.perform(get("/web/jobs/job-12/dependencies")).andExpect(status().isNotFound());
        mockMvc.perform(get("/web/jobs/job-12/bytecode")).andExpect(status().isNotFound());
    }

    @Test
    void resolutionAndMavenLogEndpointsServeTheLastBuild() throws Exception {
        WebJob job = job("job-13");
        Path project = sampleProject();
        job.succeed(new WebJobViews.JobResult(0, 1, "FAILURE"), null, project);
        var summary = new tr.ibb.phoenix.analysis.ProjectSummaryReport(1, 0, List.of(), List.of("A"), List.of(), List.of(),
                List.of(new tr.ibb.phoenix.analysis.ManualReviewItem("src/main/java/com/acme/Broken.java:1", "cannot find symbol")),
                tr.ibb.phoenix.analysis.MavenBuildStatus.FAILED, "özet");
        var build = new tr.ibb.phoenix.analysis.MavenBuildResult(tr.ibb.phoenix.analysis.MavenBuildStatus.FAILED, 1, 10,
                "[INFO] Scanning\n[ERROR] Broken.java:[1,1] cannot find symbol\n");
        job.attachRecovery(new tr.ibb.phoenix.analysis.RecoveredProjectResult(project,
                new tr.ibb.phoenix.analysis.JarAnalysisReport(null, List.of(), List.of(), null, List.of()),
                null, List.of(), null, build, summary));
        when(jobStore.find("job-13")).thenReturn(Optional.of(job));

        mockMvc.perform(get("/web/jobs/job-13/resolution"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].category").value("COMPILE"))
                .andExpect(jsonPath("$.items[0].sourceFile").value("src/main/java/com/acme/Broken.java"))
                .andExpect(jsonPath("$.items[0].line").value(1));
        MvcResult log = mockMvc.perform(get("/web/jobs/job-13/maven-log"))
                .andExpect(status().isOk())
                .andReturn();
        assertTrue(log.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("[ERROR] Broken.java"));

        WebJob noBuild = job("job-14");
        noBuild.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, sampleProject());
        when(jobStore.find("job-14")).thenReturn(Optional.of(noBuild));
        mockMvc.perform(get("/web/jobs/job-14/resolution")).andExpect(status().isNotFound());
        mockMvc.perform(get("/web/jobs/job-14/maven-log")).andExpect(status().isNotFound());
    }

    private Path sampleProject() throws java.io.IOException {
        Path project = Files.createDirectories(temporaryDirectory.resolve("output/app"));
        Path sources = Files.createDirectories(project.resolve("src/main/java/com/acme"));
        Files.writeString(sources.resolve("Broken.java"), "class Broken { String ş = \"ğ\"; }");
        Files.writeString(project.resolve("pom.xml"), "<project/>");
        Files.createDirectories(project.resolve("lib"));
        Files.write(project.resolve("lib/dep.jar"), new byte[] {'P', 'K', 3, 4, 0, 0});
        Files.createDirectories(project.resolve("target/classes"));
        Files.writeString(project.resolve("target/classes/A.class"), "x");
        return project;
    }

    private WebJob job(String id) {
        return new WebJob(id, "app.jar", 1, "00", WebJobProfile.FULL, "CFR", temporaryDirectory, Instant.now());
    }
}
