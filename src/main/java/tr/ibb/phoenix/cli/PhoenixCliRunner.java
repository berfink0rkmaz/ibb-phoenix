package tr.ibb.phoenix.cli;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tr.ibb.phoenix.analysis.MavenCompilationError;
import tr.ibb.phoenix.analysis.RecoveredProjectGenerator;
import tr.ibb.phoenix.analysis.RecoveredProjectResult;

/** Runs one JAR recovery request when the application is launched from the command line. */
@Component
@ConditionalOnProperty(name = "phoenix.cli.enabled", havingValue = "true")
public class PhoenixCliRunner implements ApplicationRunner, ExitCodeGenerator {
    private final RecoveredProjectGenerator projectGenerator;
    private int exitCode;

    public PhoenixCliRunner(RecoveredProjectGenerator projectGenerator) {
        this.projectGenerator = projectGenerator;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        PhoenixCliCommand.Request request;
        try {
            request = PhoenixCliCommand.parse(arguments.getSourceArgs());
        } catch (IllegalArgumentException invalidArguments) {
            System.err.println("Error: " + invalidArguments.getMessage());
            System.err.print(PhoenixCliCommand.helpText());
            exitCode = 2;
            return;
        }

        if (request.help()) {
            System.out.print(PhoenixCliCommand.helpText());
            return;
        }

        try {
            RecoveredProjectResult result = projectGenerator.generate(
                    request.inputJar(), request.outputDirectory());
            System.out.println("Project: " + result.projectDirectory());
            System.out.println("Build status: " + result.buildResult().status());
            System.out.println("Compiled classes: " + result.summaryReport().compiledClasses()
                    + "/" + result.summaryReport().totalClasses());
            System.out.println("Summary report: " + result.projectDirectory().resolve("summary-report.md"));

            if (!result.buildResult().successful()) {
                for (MavenCompilationError error : result.buildResult().compilationErrors()) {
                    String location = error.file() + ":" + error.line()
                            + (error.column() == null ? "" : ":" + error.column());
                    System.err.println("Compile error at " + location + ": " + error.message());
                }
                if (result.buildResult().compilationErrors().isEmpty()) {
                    System.err.println("Build failed. See the summary report for remaining review items.");
                }
                exitCode = 1;
            }
        } catch (Exception failure) {
            String message = failure.getMessage();
            System.err.println("Error: " + (message == null ? failure.getClass().getSimpleName() : message));
            exitCode = 1;
        }
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
