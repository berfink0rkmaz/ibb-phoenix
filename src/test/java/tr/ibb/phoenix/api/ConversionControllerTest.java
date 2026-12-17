package tr.ibb.phoenix.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tr.ibb.phoenix.analysis.MavenBuildResult;
import tr.ibb.phoenix.analysis.MavenBuildStatus;
import tr.ibb.phoenix.analysis.ProjectSummaryReport;
import tr.ibb.phoenix.analysis.RecoveredProjectGenerator;
import tr.ibb.phoenix.analysis.RecoveredProjectResult;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ConversionControllerTest {
    // The real generator runs Maven; this test replaces it with one that writes a small project.
    private final RecoveredProjectGenerator generator = mock(RecoveredProjectGenerator.class);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new ConversionController(generator))
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    @Test
    void returnsGeneratedProjectAsZipWithoutTargetFolder() throws Exception {
        doAnswer(invocation -> {
            Path inputJar = invocation.getArgument(0);
            Path output = invocation.getArgument(1);
            assertEquals("fixture-simple.jar", inputJar.getFileName().toString());
            write(output.resolve("pom.xml"), "<project/>");
            write(output.resolve(".mvn/maven.config"), "-s\nsettings.xml\n");
            write(output.resolve("src/main/java/demo/Hello.java"), "class Hello {}");
            write(output.resolve("summary-report.md"), "# Derleme özeti");
            write(output.resolve("target/classes/demo/Hello.class"), "compiled");
            return result(MavenBuildStatus.SUCCESS, 6, 6);
        }).when(generator).generate(any(), any());

        MvcResult response = mockMvc.perform(multipart("/convert").file(fixtureSimple()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/zip"))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"fixture-simple-project.zip\""))
                .andExpect(header().string("X-Phoenix-Build-Status", "SUCCESS"))
                .andExpect(header().string("X-Phoenix-Compiled-Classes", "6/6"))
                .andReturn();

        List<String> entries = zipEntries(response.getResponse().getContentAsByteArray());
        assertTrue(entries.contains("fixture-simple/pom.xml"), entries.toString());
        assertTrue(entries.contains("fixture-simple/.mvn/maven.config"), entries.toString());
        assertTrue(entries.contains("fixture-simple/src/main/java/demo/Hello.java"), entries.toString());
        assertTrue(entries.contains("fixture-simple/summary-report.md"), entries.toString());
        assertTrue(entries.stream().noneMatch(entry -> entry.startsWith("fixture-simple/target")), entries.toString());
    }

    @Test
    void stillReturnsProjectWhenCompilationFails() throws Exception {
        doAnswer(invocation -> {
            write(invocation.<Path>getArgument(1).resolve("pom.xml"), "<project/>");
            return result(MavenBuildStatus.FAILED, 6, 0);
        }).when(generator).generate(any(), any());

        mockMvc.perform(multipart("/convert").file(fixtureSimple()))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Phoenix-Build-Status", "FAILED"))
                .andExpect(header().string("X-Phoenix-Compiled-Classes", "0/6"));
    }

    @Test
    void reportsGenerationErrorAsJson() throws Exception {
        doThrow(new IOException("Output directory is not empty")).when(generator).generate(any(), any());

        mockMvc.perform(multipart("/convert").file(fixtureSimple()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("Processing failed: Output directory is not empty"));
    }

    @Test
    void rejectsFileThatIsNotAJar() throws Exception {
        MockMultipartFile text = new MockMultipartFile("file", "notes.jar", "text/plain", "hello".getBytes());

        mockMvc.perform(multipart("/convert").file(text))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Uploaded file is not a valid JAR"));
    }

    private static MockMultipartFile fixtureSimple() throws IOException {
        return new MockMultipartFile("file", "fixture-simple.jar", "application/java-archive",
                Files.readAllBytes(Path.of("fixtures/boot/fixture-simple.jar")));
    }

    private static RecoveredProjectResult result(MavenBuildStatus status, int total, int compiled) {
        MavenBuildResult build = new MavenBuildResult(status, status == MavenBuildStatus.SUCCESS ? 0 : 1, 1, "");
        ProjectSummaryReport summary = new ProjectSummaryReport(
                total, compiled, List.of(), List.of(), List.of(), List.of(), List.of(), status,
                total + " sınıf bulundu; " + compiled + " tanesi derlendi.");
        return new RecoveredProjectResult(null, null, null, List.of(), null, build, summary);
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static List<String> zipEntries(byte[] zip) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                names.add(entry.getName());
            }
        }
        return names;
    }
}
