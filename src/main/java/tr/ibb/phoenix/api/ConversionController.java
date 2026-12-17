package tr.ibb.phoenix.api;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tr.ibb.phoenix.analysis.ProjectSummaryReport;
import tr.ibb.phoenix.analysis.RecoveredProjectGenerator;
import tr.ibb.phoenix.analysis.RecoveredProjectResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** REST endpoint that converts an uploaded JAR into a Maven project and returns it as a ZIP. */
@RestController
public class ConversionController {
    static final MediaType APPLICATION_ZIP = MediaType.parseMediaType("application/zip");

    private final RecoveredProjectGenerator projectGenerator;

    public ConversionController(RecoveredProjectGenerator projectGenerator) {
        this.projectGenerator = projectGenerator;
    }

    /**
     * Runs the same flow as the CLI (analyze, decompile, pom, compile, report) and returns the
     * generated project. A failed compilation still returns the project: the summary report
     * inside the ZIP and the X-Phoenix-* headers say what needs manual work.
     */
    @PostMapping(path = "/convert", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> convert(@RequestParam("file") MultipartFile file) throws IOException {
        Path workDirectory = Files.createTempDirectory("phoenix-convert-");
        try {
            Path jar = UploadedJars.save(file, workDirectory.resolve("input"));
            String projectName = UploadedJars.baseName(jar);
            Path projectDirectory = workDirectory.resolve("output").resolve(projectName);

            RecoveredProjectResult result = projectGenerator.generate(jar, projectDirectory);
            byte[] zip = ProjectZipper.zip(projectDirectory, projectName);

            ProjectSummaryReport summary = result.summaryReport();
            return ResponseEntity.ok()
                    .contentType(APPLICATION_ZIP)
                    .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                            .filename(projectName + "-project.zip").build().toString())
                    .header("X-Phoenix-Build-Status", result.buildResult().status().name())
                    .header("X-Phoenix-Compiled-Classes",
                            summary.compiledClasses() + "/" + summary.totalClasses())
                    .body(zip);
        } finally {
            UploadedJars.deleteRecursively(workDirectory);
        }
    }
}
