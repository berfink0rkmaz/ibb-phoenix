package tr.ibb.phoenix;

import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.Arrays;
import java.util.Map;

/**
 * Starts ibb-phoenix as a one-shot command line tool (default) or, with
 * {@code --phoenix.mode=server}, as a REST server that keeps running.
 */
@SpringBootApplication
public class PhoenixApplication {
    static final String SERVER_MODE_ARGUMENT = "--phoenix.mode=server";

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(PhoenixApplication.class);
        application.setBannerMode(Banner.Mode.OFF);

        if (isServerMode(args)) {
            // REST mode: start the embedded web server and do not run the CLI.
            application.setWebApplicationType(WebApplicationType.SERVLET);
            application.setDefaultProperties(Map.of("phoenix.cli.enabled", "false"));
            application.run(args);
            return;
        }

        application.setWebApplicationType(WebApplicationType.NONE);
        application.setDefaultProperties(Map.of(
                "phoenix.cli.enabled", "true",
                "spring.main.banner-mode", "off",
                "logging.level.root", "OFF"));
        ConfigurableApplicationContext context = application.run(args);
        int exitCode = SpringApplication.exit(context);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    static boolean isServerMode(String[] args) {
        return Arrays.asList(args).contains(SERVER_MODE_ARGUMENT);
    }
}
