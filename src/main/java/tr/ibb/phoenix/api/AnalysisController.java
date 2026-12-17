package tr.ibb.phoenix.api;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tr.ibb.phoenix.analysis.JarAnalysisService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** REST endpoint that analyzes an uploaded JAR and returns the analysis report as JSON. */
@RestController
public class AnalysisController {
    private final JarAnalysisService analysisService;

    public AnalysisController(JarAnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    /** Accepts a multipart upload in the "file" part, e.g. curl -F "file=@app.jar" .../analyze. */
    @PostMapping(path = "/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<String> analyze(@RequestParam("file") MultipartFile file) throws IOException {
        // The upload is written into its own temporary folder and removed after the analysis.
        Path workDirectory = Files.createTempDirectory("phoenix-analyze-");
        try {
            Path jar = UploadedJars.save(file, workDirectory);
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(analysisService.analyzeAsJson(jar));
        } finally {
            UploadedJars.deleteRecursively(workDirectory);
        }
    }
}
