package tr.ibb.phoenix.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tr.ibb.phoenix.analysis.ClassFileAnalyzer;
import tr.ibb.phoenix.analysis.FrameworkDetector;
import tr.ibb.phoenix.analysis.JarAnalysisService;
import tr.ibb.phoenix.analysis.JarClassAnalyzer;
import tr.ibb.phoenix.analysis.LibraryCatalogResult;
import tr.ibb.phoenix.archive.JarInspector;
import tr.ibb.phoenix.archive.JarMetadataReader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AnalysisControllerTest {
    // The catalog provider is replaced so the test never calls Artifactory over the network.
    private final JarAnalysisService analysisService = new JarAnalysisService(
            new JarInspector(),
            new JarClassAnalyzer(new ClassFileAnalyzer()),
            new FrameworkDetector(),
            new JarMetadataReader(),
            (jarPath, packages) -> new LibraryCatalogResult(List.of(), List.of()));
    private final MockMvc mockMvc =
            MockMvcBuilders.standaloneSetup(new AnalysisController(analysisService))
                    .setControllerAdvice(new ApiExceptionHandler())
                    .build();

    @Test
    void analyzesUploadedJarAndReturnsJsonReport() throws Exception {
        MockMultipartFile jar = new MockMultipartFile("file", "fixture-simple.jar",
                "application/java-archive", Files.readAllBytes(Path.of("fixtures/boot/fixture-simple.jar")));

        mockMvc.perform(multipart("/analyze").file(jar))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jarContents.jarName").value("fixture-simple.jar"))
                .andExpect(jsonPath("$.jarContents.classFiles.length()").value(6))
                .andExpect(jsonPath("$.classes[0].javaVersion").value("Java 8"));
    }

    @Test
    void rejectsEmptyUpload() throws Exception {
        MockMultipartFile empty = new MockMultipartFile("file", "empty.jar", "application/java-archive", new byte[0]);

        mockMvc.perform(multipart("/analyze").file(empty))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Uploaded file is empty"));
    }

    @Test
    void rejectsFileThatIsNotAJar() throws Exception {
        MockMultipartFile text = new MockMultipartFile("file", "notes.jar", "text/plain", "hello".getBytes());

        mockMvc.perform(multipart("/analyze").file(text))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Uploaded file is not a valid JAR"));
    }

    @Test
    void rejectsRequestWithoutFilePart() throws Exception {
        mockMvc.perform(multipart("/analyze"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Multipart part 'file' is required"));
    }

    @Test
    void keepsOnlySafeJarFileNames() {
        assertEquals("app.jar", UploadedJars.safeFileName("../../app.jar"));
        assertEquals("app.jar", UploadedJars.safeFileName("C:\\tmp\\app.jar"));
        assertEquals("my_app.jar", UploadedJars.safeFileName("my app.jar"));
        assertEquals("upload.jar", UploadedJars.safeFileName("notes.txt"));
        assertEquals("upload.jar", UploadedJars.safeFileName(".jar"));
        assertEquals("upload.jar", UploadedJars.safeFileName(null));
    }
}
