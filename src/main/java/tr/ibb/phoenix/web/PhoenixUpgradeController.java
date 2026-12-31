package tr.ibb.phoenix.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tr.ibb.phoenix.upgrade.UpgradeJob;
import tr.ibb.phoenix.upgrade.UpgradeJobStore;
import tr.ibb.phoenix.upgrade.SourceRelease;
import tr.ibb.phoenix.upgrade.UpgradeState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * Starts Java version conversion jobs, either from an uploaded Maven project ZIP or from a
 * finished full recovery. Both answer 201 with the new job; errors come as {@code {"error": "..."}}.
 */
@RestController
@RequestMapping("/web/upgrade")
@ConditionalOnWebApplication
public class PhoenixUpgradeController {
    private final UpgradeJobStore upgradeJobs;
    private final WebJobStore recoveryJobs;

    public PhoenixUpgradeController(UpgradeJobStore upgradeJobs, WebJobStore recoveryJobs) {
        this.upgradeJobs = upgradeJobs;
        this.recoveryJobs = recoveryJobs;
    }

    /**
     * What the browser gets back about a conversion job. {@code sourceRelease} is the Java release
     * read from pom.xml ({@code sourceOrigin} says where); when it is null, {@code sourceMessage}
     * says why and the page asks the user. {@code supported} is false for null and for releases
     * other than 8, 11, 17, 21, 25.
     */
    public record UpgradeJobView(String id, String projectName, String recoveryJobId, UpgradeState state,
                                 Integer sourceRelease, String sourceOrigin, String sourceMessage, boolean supported) {
        static UpgradeJobView of(UpgradeJob job) {
            SourceRelease source = job.detectedJavaVersion();
            return new UpgradeJobView(job.id(), job.projectName(), job.recoveryJobId(), job.state(),
                    source.release(), source.origin(), source.message(), source.supported());
        }
    }

    /** A Maven project as a ZIP; the ZIP is written to a temporary file and deleted once the job exists. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UpgradeJobView> upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("Yüklenen dosya boş");
        }
        String name = file.getOriginalFilename() == null ? "" : Path.of(file.getOriginalFilename()).getFileName().toString();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IllegalArgumentException("Yalnızca .zip dosyası yüklenebilir");
        }
        Path upload = Files.createTempFile("phoenix-upgrade-upload-", ".zip");
        try {
            file.transferTo(upload);
            UpgradeJob job = upgradeJobs.createFromZip(upload, name);
            return ResponseEntity.status(HttpStatus.CREATED).body(UpgradeJobView.of(job));
        } finally {
            Files.deleteIfExists(upload);
        }
    }

    /** The project of a finished full recovery; the project name is the recovered JAR's name. */
    @PostMapping("/from-recovery/{recoveryId}")
    public ResponseEntity<UpgradeJobView> fromRecovery(@PathVariable String recoveryId) throws IOException {
        WebJob recovery = recoveryJobs.find(recoveryId).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Kurtarma işi bulunamadı veya süresi doldu"));
        if (!PhoenixWebController.upgradable(recovery)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Bu kurtarma işi yükseltmeye uygun değil (iş bitmedi, başarısız oldu veya hızlı röntgen)");
        }
        UpgradeJob job = upgradeJobs.create(recovery.projectDirectory(), recovery.fileName(), recovery.id());
        return ResponseEntity.status(HttpStatus.CREATED).body(UpgradeJobView.of(job));
    }

    /** The job as it is now. Step 13 of the upgrade plan adds the changed files, notes and build result. */
    @GetMapping("/{id}")
    public UpgradeJobView job(@PathVariable String id) {
        return upgradeJobs.find(id).map(UpgradeJobView::of).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Dönüşüm işi bulunamadı veya süresi doldu"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(Map.of("error", exception.getMessage()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> status(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode()).body(Map.of("error", String.valueOf(exception.getReason())));
    }
}
