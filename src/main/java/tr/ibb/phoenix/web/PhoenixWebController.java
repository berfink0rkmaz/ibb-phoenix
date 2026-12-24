package tr.ibb.phoenix.web;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import tr.ibb.phoenix.decompile.DecompilerSelector;
import tr.ibb.phoenix.web.WebJobViews.JobResult;
import tr.ibb.phoenix.web.WebJobViews.RecentJob;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Serves the Thymeleaf web studio pages. The REST endpoints in {@code tr.ibb.phoenix.api} stay unchanged. */
@Controller
@ConditionalOnWebApplication
public class PhoenixWebController {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    /** A class from each decompiler library, used to read the library's version from its JAR. */
    private static final Map<String, String> LIBRARY_CLASSES = Map.of(
            "cfr", "org.benf.cfr.reader.api.CfrDriver",
            "vineflower", "org.jetbrains.java.decompiler.main.Fernflower");

    private final ArtifactoryStatusService artifactoryStatusService;
    private final WebJobStore jobStore;
    private final DecompilerSelector decompilerSelector;

    public PhoenixWebController(
            ArtifactoryStatusService artifactoryStatusService,
            WebJobStore jobStore,
            DecompilerSelector decompilerSelector) {
        this.artifactoryStatusService = artifactoryStatusService;
        this.jobStore = jobStore;
        this.decompilerSelector = decompilerSelector;
    }

    /** One choice in the "Decompiler Motoru" list, for example value "cfr", label "CFR 0.152". */
    public record DecompilerOption(String value, String label) {
    }

    @GetMapping("/")
    public String index(Model model) {
        model.addAttribute("artifactoryHost", artifactoryStatusService.displayHost());
        model.addAttribute("decompilers", decompilerOptions());
        model.addAttribute("profiles", WebJobProfile.values());
        model.addAttribute("recentJobs", recentJobs());
        return "index";
    }

    /**
     * The studio of one finished job. For now it shows the four score cards and the download
     * buttons; the code tabs are added in the next steps.
     */
    @GetMapping("/studio/{id}")
    public String studio(@PathVariable String id, Model model, HttpServletResponse response) {
        model.addAttribute("artifactoryHost", artifactoryStatusService.displayHost());
        Optional<WebJob> found = jobStore.find(id);
        if (found.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            model.addAttribute("job", null);
            return "studio";
        }
        WebJob job = found.get();
        model.addAttribute("job", toRecentJob(job));
        model.addAttribute("scorecard", job.scorecard());
        model.addAttribute("hasProject", job.profile() == WebJobProfile.FULL && job.projectDirectory() != null);
        return "studio";
    }

    /** The Java LTS releases the upgrade studio offers. */
    static final List<Integer> UPGRADE_TARGETS = List.of(11, 17, 21);

    /**
     * Module 2, the Java upgrade studio. Without a job it lists the recovered projects to choose
     * from. Only the page is here; the upgrade engine (its REST endpoints) is still to be written.
     */
    @GetMapping({"/upgrade", "/upgrade/{id}"})
    public String upgrade(
            @PathVariable(required = false) String id,
            @RequestParam(name = "target", required = false) Integer target,
            Model model,
            HttpServletResponse response) {
        model.addAttribute("artifactoryHost", artifactoryStatusService.displayHost());
        model.addAttribute("activeMode", "upgrade");
        model.addAttribute("targets", UPGRADE_TARGETS);
        model.addAttribute("projects", jobStore.recent().stream()
                .filter(PhoenixWebController::upgradable)
                .map(PhoenixWebController::toRecentJob)
                .toList());
        if (id == null) {
            model.addAttribute("job", null);
            return "upgrade";
        }
        Optional<WebJob> found = jobStore.find(id).filter(PhoenixWebController::upgradable);
        if (found.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            model.addAttribute("job", null);
            model.addAttribute("missing", true);
            return "upgrade";
        }
        WebJob job = found.get();
        Integer current = job.scorecard() == null ? null : javaRelease(job.scorecard().mainJavaVersion());
        int selected = target != null && UPGRADE_TARGETS.contains(target) && (current == null || target > current)
                ? target
                : UPGRADE_TARGETS.stream().filter(t -> current == null || t > current).reduce((a, b) -> b).orElse(21);
        model.addAttribute("job", toRecentJob(job));
        model.addAttribute("scorecard", job.scorecard());
        model.addAttribute("currentRelease", current);
        model.addAttribute("selectedTarget", selected);
        return "upgrade";
    }

    /** A finished full recovery whose project folder is still there can be upgraded. */
    private static boolean upgradable(WebJob job) {
        return job.profile() == WebJobProfile.FULL && job.status() == WebJob.Status.SUCCEEDED
                && job.projectDirectory() != null;
    }

    /** "Java 8" → 8, "Java 1.6" → 6; null when the text has no number. */
    static Integer javaRelease(String javaVersion) {
        if (javaVersion == null) {
            return null;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("(?:1\\.)?(\\d+)").matcher(javaVersion);
        return matcher.find() ? Integer.valueOf(matcher.group(1)) : null;
    }

    /** Only the "recent projects" card, so the page can refresh it after a job ends. */
    @GetMapping("/web/jobs/recent")
    public String recent(Model model) {
        model.addAttribute("recentJobs", recentJobs());
        return "fragments/recent :: recent";
    }

    /** Called by the top bar after the page has loaded, so a slow Artifactory never delays the page. */
    @GetMapping("/web/artifactory/status")
    @ResponseBody
    public ArtifactoryStatus artifactoryStatus() {
        return artifactoryStatusService.check();
    }

    List<DecompilerOption> decompilerOptions() {
        return decompilerSelector.availableNames().stream()
                .map(name -> {
                    String value = name.toLowerCase(Locale.ROOT);
                    String version = libraryVersion(LIBRARY_CLASSES.get(value));
                    return new DecompilerOption(value, version == null ? name : name + " " + version);
                })
                .toList();
    }

    private List<RecentJob> recentJobs() {
        return jobStore.recent().stream().map(PhoenixWebController::toRecentJob).toList();
    }

    static RecentJob toRecentJob(WebJob job) {
        JobResult result = job.result();
        return new RecentJob(job.id(), job.fileName(), TIME.format(job.createdAt()), job.profile(),
                job.decompiler(), job.status(),
                result == null ? null : result.successRate(),
                result == null ? null : result.compiledClasses() + "/" + result.totalClasses() + " sınıf");
    }

    private static String libraryVersion(String className) {
        if (className == null) {
            return null;
        }
        try {
            Package libraryPackage = Class.forName(className).getPackage();
            return libraryPackage == null ? null : libraryPackage.getImplementationVersion();
        } catch (ClassNotFoundException | LinkageError missing) {
            return null;
        }
    }
}
