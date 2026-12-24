package tr.ibb.phoenix.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tr.ibb.phoenix.decompile.DecompilerSelector;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PhoenixWebController.class)
class PhoenixWebControllerTest {
    // Any link, script, stylesheet or CSS url() that would go to the internet.
    private static final Pattern EXTERNAL_RESOURCE = Pattern.compile(
            "(?i)(src|href)\\s*=\\s*[\"']\\s*(https?:)?//|url\\(\\s*[\"']?\\s*(https?:)?//|@import\\s+[\"']?(https?:)?//");

    @Autowired
    private MockMvc mockMvc;

    // Replaced so the test never calls Artifactory over the network.
    @MockitoBean
    private ArtifactoryStatusService artifactoryStatusService;

    @MockitoBean
    private WebJobStore jobStore;

    @MockitoBean
    private DecompilerSelector decompilerSelector;

    @BeforeEach
    void setUp() {
        when(decompilerSelector.availableNames()).thenReturn(List.of("CFR", "Vineflower"));
        when(jobStore.recent()).thenReturn(List.of());
    }

    @Test
    void homePageShowsTopBarWithoutExternalResources() throws Exception {
        when(artifactoryStatusService.displayHost()).thenReturn("sdlc2:8282");

        String html = mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("class=\"topbar glass-panel\""), "top bar is rendered");
        assertTrue(html.contains("JAR Kurtarma"));
        assertTrue(html.contains("Java Yükseltme"));
        assertTrue(html.contains("Artifactory: <span>sdlc2:8282</span>"));
        assertTrue(html.contains("id=\"theme-toggle\""));
        assertTrue(html.contains("/css/phoenix.css"));
        assertTrue(html.contains("id=\"drop-zone\""), "upload stage is rendered");
        assertTrue(html.contains("value=\"cfr\""));
        assertTrue(html.contains("value=\"vineflower\""));
        assertTrue(html.contains("value=\"FULL\""));
        assertTrue(html.contains("value=\"QUICK\""));
        assertTrue(html.contains("Son 1 saatte kurtarılan proje yok."));
        assertTrue(html.contains("id=\"progress-modal\""), "progress window is rendered");
        assertFalse(EXTERNAL_RESOURCE.matcher(html).find(), "page must not load anything from the internet");
    }

    @Test
    void returnsArtifactoryStatusAsJson() throws Exception {
        when(artifactoryStatusService.check()).thenReturn(new ArtifactoryStatus("sdlc2:8282", true, 12, 200));

        mockMvc.perform(get("/web/artifactory/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.host").value("sdlc2:8282"))
                .andExpect(jsonPath("$.reachable").value(true))
                .andExpect(jsonPath("$.latencyMs").value(12));
    }

    @Test
    void recentCardListsJobsWithSuccessRate(@TempDir Path temporaryDirectory) throws Exception {
        WebJob finished = new WebJob("job-1", "legacy-app.jar", 10, "ab", WebJobProfile.FULL, "CFR",
                temporaryDirectory, Instant.now());
        finished.succeed(new WebJobViews.JobResult(41, 43, "SUCCESS"));
        WebJob quick = new WebJob("job-2", "other.jar", 10, "cd", WebJobProfile.QUICK, "Vineflower",
                temporaryDirectory, Instant.now());
        quick.succeed(null);
        when(jobStore.recent()).thenReturn(List.of(finished, quick));

        String html = mockMvc.perform(get("/web/jobs/recent"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("id=\"recent-card\""));
        assertTrue(html.contains("legacy-app.jar"));
        assertTrue(html.contains("%95 başarı"), html);
        assertTrue(html.contains("pill-ok"));
        assertTrue(html.contains("Röntgen"));
        assertTrue(html.contains("href=\"/studio/job-1\""), "finished jobs open in the studio");
        assertTrue(html.contains("Stüdyoda Aç"));
        assertFalse(html.contains("<html"), "only the fragment is returned");
    }

    @Test
    void studioShowsTheFourScoreCardsAndDownloads(@TempDir Path temporaryDirectory) throws Exception {
        WebJob job = new WebJob("job-7", "legacy-app.jar", 10, "ab", WebJobProfile.FULL, "CFR",
                temporaryDirectory, Instant.now());
        Scorecard scorecard = new Scorecard(true, 41, 43, "FAILED", "43 sınıf bulundu: 41 sınıfta derleme hatası yok.",
                5, "Java 8", List.of(new Scorecard.VersionCount("Java 8", 43)), 8,
                25, 2, 3, 4, 2, List.of("Spring Boot", "Jackson"));
        job.succeed(new WebJobViews.JobResult(41, 43, "FAILED"), scorecard, temporaryDirectory);
        when(jobStore.find("job-7")).thenReturn(java.util.Optional.of(job));

        String html = mockMvc.perform(get("/studio/job-7"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("--rate: 95"), "ring is filled to the success rate");
        assertTrue(html.contains("ring-ok"));
        assertTrue(html.contains("data-testid=\"compiled\">41<"));
        assertTrue(html.contains("data-testid=\"total\">43<"));
        assertTrue(html.contains("data-testid=\"found\">25<"));
        assertTrue(html.contains("data-testid=\"unverified\">3<"));
        assertTrue(html.contains("data-testid=\"not-found\">2<"));
        assertTrue(html.contains("pom.xml hedefi: Java 8"));
        assertTrue(html.contains("Spring Boot"));
        assertTrue(html.contains("href=\"/web/jobs/job-7/report.md\""));
        assertTrue(html.contains("href=\"/web/jobs/job-7/project.zip\""));
        assertTrue(html.contains("43 sınıf bulundu: 41 sınıfta derleme hatası yok."));
        assertTrue(html.contains("id=\"workspace\" data-job-id=\"job-7\""), "code studio is shown for a full recovery");
        assertTrue(html.contains("src=\"/vendor/highlight/highlight.min.js\""), "highlight.js comes from the application");
        assertTrue(html.contains("src=\"/js/editor.js\""));
        assertFalse(EXTERNAL_RESOURCE.matcher(html).find(), "page must not load anything from the internet");
    }

    @Test
    void upgradePageOffersOnlyNewerLtsReleasesAndListsRecoveredProjects(@TempDir Path temporaryDirectory) throws Exception {
        WebJob job = new WebJob("job-8", "legacy-app.jar", 10, "ab", WebJobProfile.FULL, "CFR",
                temporaryDirectory, Instant.now());
        Scorecard scorecard = new Scorecard(true, 41, 43, "FAILED", "özet", 5, "Java 11",
                List.of(new Scorecard.VersionCount("Java 11", 43)), 11, 25, 2, 3, 4, 2, List.of());
        job.succeed(new WebJobViews.JobResult(41, 43, "FAILED"), scorecard, temporaryDirectory);
        when(jobStore.find("job-8")).thenReturn(java.util.Optional.of(job));
        when(jobStore.recent()).thenReturn(List.of(job));

        String page = mockMvc.perform(get("/upgrade/job-8").param("target", "21"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(page.contains("data-job-id=\"job-8\""));
        assertTrue(page.contains("Java 11</strong>"), "the current target is shown");
        assertTrue(Pattern.compile("value=\"11\"[^>]*disabled").matcher(page).find(), "Java 11 is not newer, so it cannot be chosen");
        assertTrue(Pattern.compile("value=\"21\"[^>]*checked").matcher(page).find());
        assertTrue(page.contains("src=\"/js/upgrade.js\""));
        assertTrue(Pattern.compile("<a(?=[^>]*mode-option active)[^>]*>Java Yükseltme</a>").matcher(page).find(),
                "the top bar marks the upgrade mode");
        assertFalse(EXTERNAL_RESOURCE.matcher(page).find());

        String chooser = mockMvc.perform(get("/upgrade"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(chooser.contains("href=\"/upgrade/job-8\""), "recovered projects can be chosen");

        when(jobStore.find("gone")).thenReturn(java.util.Optional.empty());
        mockMvc.perform(get("/upgrade/gone")).andExpect(status().isNotFound());
    }

    @Test
    void studioOfUnknownJobIsNotFound() throws Exception {
        when(jobStore.find("gone")).thenReturn(java.util.Optional.empty());

        String html = mockMvc.perform(get("/studio/gone"))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        assertTrue(html.contains("Proje bulunamadı"));
    }

    @Test
    void servesLocalStaticFiles() throws Exception {
        mockMvc.perform(get("/css/phoenix.css")).andExpect(status().isOk());
        mockMvc.perform(get("/js/theme.js")).andExpect(status().isOk());
        mockMvc.perform(get("/js/topbar.js")).andExpect(status().isOk());
        mockMvc.perform(get("/js/upload.js")).andExpect(status().isOk());
        mockMvc.perform(get("/js/progress.js")).andExpect(status().isOk());
    }

    @Test
    void templatesAndStaticFilesDoNotUseCdn() throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Stream.concat(
                Files.walk(Path.of("src/main/resources/templates")),
                Files.walk(Path.of("src/main/resources/static")))) {
            files = walk.filter(Files::isRegularFile)
                    .filter(path -> path.toString().matches(".*\\.(html|css|js)$"))
                    .toList();
        }

        assertFalse(files.isEmpty());
        for (Path file : files) {
            String text = Files.readString(file);
            assertFalse(EXTERNAL_RESOURCE.matcher(text).find(), file + " must not load anything from the internet");
        }
    }
}
