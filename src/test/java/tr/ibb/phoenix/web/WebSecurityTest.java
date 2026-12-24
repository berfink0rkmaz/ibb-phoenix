package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import tr.ibb.phoenix.api.ApiExceptionHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The four technical rules of the frontend plan that can be checked automatically: no CDN, no
 * file outside the project through the studio's file endpoints, and the REST error handler
 * limited to the api package (so it never answers for the Thymeleaf pages).
 */
@WebMvcTest(PhoenixWebJobController.class)
@org.springframework.context.annotation.Import(SourceCrossReferenceService.class)
class WebSecurityTest {
    private static final Path RESOURCES = Path.of("src/main/resources");

    /** An address the browser would fetch: src/href to another host, url(//...), @import or a plain http(s) URL. */
    private static final Pattern EXTERNAL = Pattern.compile(
            "(?:src|href)\\s*=\\s*[\"']\\s*(?:https?:)?//|url\\(\\s*[\"']?\\s*(?:https?:)?//|@import|https?://");
    /** XML namespace names look like URLs but are never fetched. */
    private static final Pattern NAMESPACE = Pattern.compile("https?://www\\.w3\\.org/");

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
    void pagesStylesAndScriptsLoadNothingFromOtherHosts() throws IOException {
        List<String> findings = new ArrayList<>();
        try (Stream<Path> files = Stream.concat(
                Files.walk(RESOURCES.resolve("templates")), Files.walk(RESOURCES.resolve("static")))) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = file.toString().replace('\\', '/');
                // The vendored highlight.js is a minified third-party file served from here; its
                // comments mention its own web site, which the browser never loads.
                if (name.contains("/static/vendor/") || !name.matches(".*\\.(html|css|js)$")) {
                    continue;
                }
                String text = NAMESPACE.matcher(Files.readString(file, StandardCharsets.UTF_8)).replaceAll("");
                Matcher matcher = EXTERNAL.matcher(text);
                while (matcher.find()) {
                    findings.add(name + ": " + matcher.group());
                }
            }
        }
        assertTrue(findings.isEmpty(), "external addresses found: " + findings);
        assertTrue(Files.isRegularFile(RESOURCES.resolve("static/vendor/highlight/highlight.min.js")),
                "highlight.js is served by the application");
    }

    @Test
    void restErrorHandlerOnlyAnswersForTheApiPackage() {
        RestControllerAdvice advice = ApiExceptionHandler.class.getAnnotation(RestControllerAdvice.class);
        assertArrayEquals(new String[] {"tr.ibb.phoenix.api"}, advice.basePackages());
    }

    @Test
    void fileEndpointsStayInsideTheProject() throws Exception {
        Path project = Files.createDirectories(temporaryDirectory.resolve("work/output/app"));
        Files.createDirectories(project.resolve("src/main/java/a"));
        Files.writeString(project.resolve("src/main/java/a/A.java"), "package a; class A {}");
        Path secret = Files.writeString(temporaryDirectory.resolve("work/secret.java"), "class Secret {}");
        WebJob job = new WebJob("job-s", "app.jar", 1, "00", WebJobProfile.FULL, "CFR",
                temporaryDirectory.resolve("work"), Instant.now());
        job.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, project);
        when(jobStore.find("job-s")).thenReturn(Optional.of(job));

        List<String> escapes = List.of("../secret.java", "../../work/secret.java", "src/../../secret.java",
                "src/main/java/../../../../secret.java", secret.toString(), "", "   ");
        for (String endpoint : List.of("file", "usages")) {
            for (String path : escapes) {
                int code = mockMvc.perform(get("/web/jobs/job-s/" + endpoint).param("path", path))
                        .andReturn().getResponse().getStatus();
                assertTrue(code == 400 || code == 404, endpoint + " with '" + path + "' answered " + code);
            }
        }
        mockMvc.perform(get("/web/jobs/job-s/file").param("path", "src/main/java/a/A.java")).andExpect(status().isOk());
    }

    @Test
    void aLinkInsideTheProjectThatPointsOutsideIsNotServed() throws Exception {
        Path project = Files.createDirectories(temporaryDirectory.resolve("work/output/app"));
        Path secret = Files.writeString(temporaryDirectory.resolve("secret.txt"), "gizli");
        try {
            Files.createSymbolicLink(project.resolve("link.txt"), secret);
        } catch (UnsupportedOperationException | IOException | SecurityException notSupported) {
            assumeTrue(false, "symbolic links are not available here");
        }
        WebJob job = new WebJob("job-l", "app.jar", 1, "00", WebJobProfile.FULL, "CFR",
                temporaryDirectory.resolve("work"), Instant.now());
        job.succeed(new WebJobViews.JobResult(1, 1, "SUCCESS"), null, project);
        when(jobStore.find("job-l")).thenReturn(Optional.of(job));

        int code = mockMvc.perform(get("/web/jobs/job-l/file").param("path", "link.txt"))
                .andReturn().getResponse().getStatus();
        assertTrue(code == 400 || code == 404, "a symbolic link to a file outside answered " + code);
    }
}
