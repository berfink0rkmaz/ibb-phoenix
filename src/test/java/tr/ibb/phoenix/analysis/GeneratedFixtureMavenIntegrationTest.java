package tr.ibb.phoenix.analysis;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import tr.ibb.phoenix.PhoenixApplication;
import tr.ibb.phoenix.archive.ApplicationClassEntry;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs a real generated-project build only when explicitly opted in. */
@EnabledIfSystemProperty(named = "phoenix.it", matches = "true")
class GeneratedFixtureMavenIntegrationTest {
    private static final long VALIDATE_TIMEOUT_SECONDS = 180;

    @TempDir
    Path temporaryDirectory;

    @ParameterizedTest(name = "{0}: analyze, decompile, build and report")
    @MethodSource("fixtures")
    void runsTheEntireRecoveryFlowForEachFixture(String name, String jarPath) throws Exception {
        Path output = temporaryDirectory.resolve(name);
        Path localRepository = temporaryDirectory.resolve(name + "-maven-repository");
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(PhoenixApplication.class)
                .web(WebApplicationType.NONE)
                // Use public Maven Central for this local run; production keeps the internal JFrog default.
                .properties("phoenix.artifactory.base-url=https://repo.maven.apache.org/maven2")
                .properties("phoenix.maven.local-repository=" + localRepository)
                .run()) {
            RecoveredProjectResult result = context.getBean(RecoveredProjectGenerator.class).generate(
                    Path.of(jarPath), output);

            assertTrue(Files.isRegularFile(output.resolve("pom.xml")), name + " did not produce pom.xml");
            assertTrue(Files.isDirectory(output.resolve("src/main/java")), name + " did not produce Java sources");
            assertEquals(result.analysisReport().jarContents().applicationClasses().stream()
                            .filter(ApplicationClassEntry::topLevel).count(),
                    (long) result.summaryReport().totalClasses(), name + " summary has the wrong input class count");
            assertEquals(result.buildResult().status(), result.summaryReport().buildStatus());
            assertTrue(Files.isRegularFile(output.resolve("analysis-report.json")));
            assertTrue(Files.isRegularFile(output.resolve("summary-report.json")));
            assertTrue(Files.isRegularFile(output.resolve("summary-report.md")));
            assertTrue(Files.readString(output.resolve("summary-report.md"))
                    .contains(result.summaryReport().compilationSummary()));
            // "N sınıf bulundu; ..." after success or an incomplete build, "N sınıf bulundu: ..." when
            // errors point to files, so only the shared beginning is checked.
            assertTrue(result.summaryReport().compilationSummary()
                    .startsWith(result.summaryReport().totalClasses() + " sınıf bulundu"),
                    result.summaryReport().compilationSummary());
            assertTrue(result.buildResult().output().contains("Downloading from ibb-phoenix-artifactory"),
                    "Maven did not report downloading from the configured Maven mirror. Output:\n"
                            + result.buildResult().output());

            if (name.equals("fixture-simple")) {
                assertTrue(result.buildResult().successful(), buildFailureMessage(result.buildResult().output()));
                assertEquals(result.summaryReport().totalClasses(), result.summaryReport().compiledClasses());
                assertTrue(Files.isRegularFile(output.resolve(
                        "target/classes/tr/ibb/phoenix/fixture/simple/GreetingService.class")));
            } else if (!result.buildResult().successful()) {
                assertTrue(!result.summaryReport().manualActions().isEmpty(),
                        name + " build failed but the report does not explain remaining work");
            }

            Path validateLog = output.resolve("maven-validate.log");
            Process validate = new ProcessBuilder(
                    MavenProjectCompiler.command(MavenProjectCompiler.defaultMavenExecutable(), "-B", "validate"))
                    .directory(output.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(validateLog.toFile())
                    .start();
            boolean finished = validate.waitFor(VALIDATE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                validate.descendants().forEach(ProcessHandle::destroyForcibly);
                validate.destroyForcibly();
                validate.waitFor(5, TimeUnit.SECONDS);
            }
            assertTrue(finished,
                    "mvn validate exceeded its " + VALIDATE_TIMEOUT_SECONDS + " second timeout");
            int exitCode = validate.exitValue();
            String validateOutput = Files.readString(validateLog);
            assertEquals(0, exitCode, buildFailureMessage(validateOutput));
            assertTrue(validateOutput.contains("BUILD SUCCESS"), validateOutput);
        }
    }

    static Stream<Arguments> fixtures() {
        return Stream.of(
                Arguments.of("fixture-simple", "fixtures/boot/fixture-simple.jar"),
                Arguments.of("fixture-obfuscated", "fixtures/boot/fixture-obfuscated.jar"),
                Arguments.of("fixture-boot", "fixtures/boot/fixture-boot.jar"));
    }

    private static String buildFailureMessage(String output) {
        String lowerOutput = output.toLowerCase();
        if (lowerOutput.contains("unknown host")
                || lowerOutput.contains("nodename nor servname provided")
                || lowerOutput.contains("connection refused")
                || lowerOutput.contains("connect timed out")) {
            return "Maven deposuna erişilemiyor. İnternet bağlantısını kontrol edin.\n"
                    + output;
        }
        return "Gerçek Maven derlemesi başarısız oldu.\n" + output;
    }
}
