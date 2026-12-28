package tr.ibb.phoenix.web;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tr.ibb.phoenix.analysis.MavenCompilationError;
import tr.ibb.phoenix.api.ProjectZipper;
import tr.ibb.phoenix.web.WebJobViews.JobView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Endpoints the web studio uses to start a job and follow its progress live. */
@RestController
@ConditionalOnWebApplication
@RequestMapping("/web/jobs")
public class PhoenixWebJobController {
    /** A progress window reconnects by itself if a connection stays open longer than this. */
    static final Duration SSE_TIMEOUT = Duration.ofMinutes(30);
    static final String SUMMARY_REPORT = "summary-report.md";
    static final MediaType MARKDOWN = new MediaType("text", "markdown", StandardCharsets.UTF_8);
    static final MediaType APPLICATION_ZIP = MediaType.parseMediaType("application/zip");
    static final long MAX_VIEWABLE_FILE_BYTES = 2L * 1024 * 1024;
    /** The terminal shows at most this much of the Maven output; its end holds the errors and the summary. */
    static final int MAX_MAVEN_LOG_CHARS = 2 * 1024 * 1024;

    private final WebJobService jobService;
    private final WebJobStore jobStore;
    private final SourceCrossReferenceService crossReferences;
    private final DecompilerDiffService diffService;

    public PhoenixWebJobController(
            WebJobService jobService,
            WebJobStore jobStore,
            SourceCrossReferenceService crossReferences,
            DecompilerDiffService diffService) {
        this.jobService = jobService;
        this.jobStore = jobStore;
        this.crossReferences = crossReferences;
        this.diffService = diffService;
    }

    /** Saves the uploaded JAR and starts the job; the answer carries the job id. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<JobView> start(
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "profile", defaultValue = "FULL") WebJobProfile profile,
            @RequestParam(name = "decompiler", defaultValue = "cfr") String decompiler) throws IOException {
        WebJob job = jobService.start(file, profile, decompiler);
        return ResponseEntity.status(HttpStatus.CREATED).body(job.view(false));
    }

    @GetMapping("/{id}")
    public JobView job(@PathVariable String id) {
        return findJob(id).view(true);
    }

    /**
     * Server-Sent Events stream: first a "snapshot" with the whole state, then "status",
     * "archive", "stage", "log" and finally "finished" events as the job runs.
     */
    @GetMapping(path = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable String id) throws IOException {
        WebJob job = findJob(id);
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT.toMillis());
        job.subscribe(emitter);
        return emitter;
    }

    /** The summary report of a finished full recovery, the same file that is inside the ZIP. */
    @GetMapping("/{id}/report.md")
    public ResponseEntity<Resource> report(@PathVariable String id) {
        WebJob job = findJob(id);
        Path report = ProjectFiles.resolveInside(job.projectDirectory(), SUMMARY_REPORT)
                .filter(Files::isRegularFile)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Bu iş için rapor yok (iş bitmedi veya hızlı röntgen)"));
        return ResponseEntity.ok()
                .contentType(MARKDOWN)
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment(
                        WebJobService.baseName(job.fileName()) + "-summary-report.md"))
                .body(new FileSystemResource(report));
    }

    /** The generated Maven project as a ZIP, without Maven's target/ folder. */
    @GetMapping("/{id}/project.zip")
    public ResponseEntity<StreamingResponseBody> projectZip(@PathVariable String id) {
        WebJob job = findJob(id);
        Path project = projectOf(job);
        String rootFolder = WebJobService.baseName(job.fileName());
        StreamingResponseBody body = output -> ProjectZipper.write(project, rootFolder, output);
        return ResponseEntity.ok()
                .contentType(APPLICATION_ZIP)
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment(rootFolder + "-project.zip"))
                .body(body);
    }

    /**
     * The project's file tree for the studio's left panel.
     *
     * @param compact join folders that hold a single sub-folder ("com/acme/app")
     */
    @GetMapping("/{id}/tree")
    public ProjectTreeBuilder.TreeNode tree(
            @PathVariable String id,
            @RequestParam(name = "compact", defaultValue = "true") boolean compact) throws IOException {
        WebJob job = findJob(id);
        return ProjectTreeBuilder.build(projectOf(job), job.fileMarkers(), compact);
    }

    /**
     * One text file of the generated project, for the code editor. The path is checked with
     * {@link ProjectFiles#resolveInside} so "../" can never read files outside the project.
     */
    @GetMapping("/{id}/file")
    public ResponseEntity<String> file(@PathVariable String id, @RequestParam("path") String path) throws IOException {
        WebJob job = findJob(id);
        Path project = projectOf(job);
        Path file = ProjectFiles.resolveInside(project, path)
                .orElseThrow(() -> new InvalidJobRequestException("Geçersiz dosya yolu: " + path));
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || insideSkippedFolder(project, file)
                // A linked folder on the way could still lead outside, so compare real paths too.
                || !file.toRealPath().startsWith(project.toRealPath())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Dosya bulunamadı: " + path);
        }
        if (Files.size(file) > MAX_VIEWABLE_FILE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "Dosya editörde açılamayacak kadar büyük (en fazla 2 MB): " + path);
        }
        byte[] content = Files.readAllBytes(file);
        if (looksBinary(content)) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "İkili (binary) dosya editörde gösterilemez: " + path);
        }
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "plain", StandardCharsets.UTF_8))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new String(content, StandardCharsets.UTF_8));
    }

    /** The javac errors of one file, shown in red boxes under the code lines. */
    @GetMapping("/{id}/errors")
    public List<MavenCompilationError> errors(@PathVariable String id, @RequestParam("path") String path) {
        WebJob job = findJob(id);
        projectOf(job);
        return job.fileMarkers().errorsIn(path);
    }

    /** "Nerede Kullanılmış?": the uses of the class declared in {@code path} in the other source files. */
    @GetMapping("/{id}/usages")
    public SourceCrossReferenceService.UsageReport usages(
            @PathVariable String id, @RequestParam("path") String path) throws IOException {
        WebJob job = findJob(id);
        Path project = projectOf(job);
        Path file = ProjectFiles.resolveInside(project, path)
                .orElseThrow(() -> new InvalidJobRequestException("Geçersiz dosya yolu: " + path));
        if (!path.endsWith(".java") || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || !file.toRealPath().startsWith(project.toRealPath())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Java dosyası bulunamadı: " + path);
        }
        return crossReferences.findUsages(project, file);
    }

    /**
     * Tab 2: starts the other decompiler the first time and lists the classes, the ones to
     * review first. While the other engine runs, the state is RUNNING and the page asks again.
     */
    @GetMapping("/{id}/compare")
    public DecompilerDiffService.Overview compare(@PathVariable String id) throws IOException {
        WebJob job = findJob(id);
        projectOf(job);
        return diffService.overview(job);
    }

    /** Both engines' code for one class. */
    @GetMapping("/{id}/compare/class")
    public DecompilerDiffService.ClassDiff compareClass(
            @PathVariable String id, @RequestParam("path") String path) throws IOException {
        WebJob job = findJob(id);
        projectOf(job);
        return diffService.diff(job, path);
    }

    /** Puts one engine's code for the class into the project and runs Maven again. */
    @PostMapping("/{id}/compare/swap")
    public DecompilerDiffService.SwapResult swap(
            @PathVariable String id,
            @RequestParam("path") String path,
            @RequestParam("engine") String engine) throws IOException {
        WebJob job = findJob(id);
        projectOf(job);
        return diffService.swap(job, path, engine);
    }

    /** Tab 3: the libraries with their version source, repository check and {@code <dependency>} block. */
    @GetMapping("/{id}/dependencies")
    public DependencyTable dependencies(@PathVariable String id) {
        WebJob job = findJob(id);
        Path project = projectOf(job);
        var recovery = job.recovery();
        if (recovery == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bu iş için kütüphane listesi yok");
        }
        return DependencyTable.of(recovery.analysisReport().libraryCatalog(), project);
    }

    /** Tab 4: ASM's view of every class, the unreadable class files and the package map. */
    @GetMapping("/{id}/bytecode")
    public BytecodeInspector bytecode(@PathVariable String id) {
        WebJob job = findJob(id);
        projectOf(job);
        var recovery = job.recovery();
        if (recovery == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bu iş için bytecode analizi yok");
        }
        return BytecodeInspector.of(recovery.analysisReport());
    }

    /** Tab 5: the "to review by hand" list with the file and line each item points to. */
    @GetMapping("/{id}/resolution")
    public ResolutionCenter resolution(@PathVariable String id) {
        WebJob job = findJob(id);
        Path project = projectOf(job);
        var recovery = job.recovery();
        if (recovery == null || recovery.summaryReport() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bu iş için inceleme listesi yok");
        }
        return ResolutionCenter.of(recovery.summaryReport(), project);
    }

    /** Tab 5: the console output of the last Maven build, as plain text (the end, if very long). */
    @GetMapping(path = "/{id}/maven-log", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> mavenLog(@PathVariable String id) {
        WebJob job = findJob(id);
        projectOf(job);
        var recovery = job.recovery();
        if (recovery == null || recovery.buildResult() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bu iş için Maven çıktısı yok");
        }
        // Secrets are masked before the log is sent to the browser.
        String output = recovery.buildResult().output() == null ? "" : LogRedactor.redact(recovery.buildResult().output());
        if (output.length() > MAX_MAVEN_LOG_CHARS) {
            int cut = output.indexOf('\n', output.length() - MAX_MAVEN_LOG_CHARS);
            output = "[… Maven çıktısının başı kısaltıldı, son " + MAX_MAVEN_LOG_CHARS / 1024 + " KB gösteriliyor …]\n"
                    + output.substring(cut < 0 ? output.length() - MAX_MAVEN_LOG_CHARS : cut + 1);
        }
        return ResponseEntity.ok().contentType(new MediaType("text", "plain", StandardCharsets.UTF_8)).body(output);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badArgument(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(Map.of("error", exception.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> notReady(IllegalStateException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", exception.getMessage()));
    }

    private static Path projectOf(WebJob job) {
        Path project = job.projectDirectory();
        if (project == null || job.profile() != WebJobProfile.FULL || !Files.isDirectory(project)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Bu iş için proje dosyaları yok (iş bitmedi veya hızlı röntgen)");
        }
        return project;
    }

    /** target/ is left out of the tree, so its files are not served either. */
    private static boolean insideSkippedFolder(Path project, Path file) {
        Path relative = project.toAbsolutePath().normalize().relativize(file);
        return relative.getNameCount() > 1 && "target".equals(relative.getName(0).toString());
    }

    /** A NUL byte in the first 8 KB means a JAR, class file or image rather than text. */
    static boolean looksBinary(byte[] content) {
        int checked = Math.min(content.length, 8192);
        for (int i = 0; i < checked; i++) {
            if (content[i] == 0) {
                return true;
            }
        }
        return false;
    }

    private static String attachment(String fileName) {
        return ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString();
    }

    private WebJob findJob(String id) {
        return jobStore.find(id).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "İş bulunamadı veya süresi doldu"));
    }

    @ExceptionHandler(InvalidJobRequestException.class)
    public ResponseEntity<Map<String, String>> invalidRequest(InvalidJobRequestException exception) {
        return ResponseEntity.badRequest().body(Map.of("error", exception.getMessage()));
    }
}
