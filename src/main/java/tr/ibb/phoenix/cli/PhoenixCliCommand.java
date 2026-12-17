package tr.ibb.phoenix.cli;

import java.nio.file.Path;

/** Parses the arguments supported by the ibb-phoenix command. */
public final class PhoenixCliCommand {
    private PhoenixCliCommand() { }

    public static Request parse(String[] args) {
        Path input = null;
        Path output = null;
        boolean help = args.length == 0;

        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            if ("--help".equals(argument) || "-h".equals(argument)) {
                help = true;
            } else if ("--output".equals(argument)) {
                if (++index >= args.length || args[index].startsWith("--")) {
                    throw new IllegalArgumentException("Missing value for --output");
                }
                output = Path.of(args[index]);
            } else if (argument.startsWith("--output=")) {
                String value = argument.substring("--output=".length());
                if (value.isBlank()) {
                    throw new IllegalArgumentException("Missing value for --output");
                }
                output = Path.of(value);
            } else if (argument.startsWith("--phoenix.") || argument.startsWith("--spring.")) {
                // Spring reads settings only in --name=value form; a separate value would be lost.
                if (!argument.contains("=")) {
                    throw new IllegalArgumentException(
                            "Settings must use --name=value form: " + argument);
                }
            } else if (argument.startsWith("-")) {
                throw new IllegalArgumentException("Unknown option: " + argument);
            } else if (input == null) {
                input = Path.of(argument);
            } else {
                throw new IllegalArgumentException("Unexpected argument: " + argument);
            }
        }

        if (help) {
            return new Request(null, null, true);
        }
        if (input == null) {
            throw new IllegalArgumentException("Input JAR is required");
        }
        if (output == null) {
            throw new IllegalArgumentException("--output <directory> is required");
        }
        return new Request(input, output, false);
    }

    public static String helpText() {
        return """
                Usage: ibb-phoenix <input.jar> --output <directory>

                Options:
                  --output <directory>    Directory for the recovered Maven project (must be empty)
                  --phoenix.decompiler=X  Decompiler to use: cfr (default) or vineflower
                  --phoenix.mode=server   Start the REST server instead (POST /analyze, POST /convert)
                  -h, --help              Show this help

                Exit codes:
                  0  project generated and compiled
                  1  project generated but compilation failed, or generation failed
                  2  invalid command line arguments

                Example:
                  ibb-phoenix input.jar --output ./project
                """;
    }

    public record Request(Path inputJar, Path outputDirectory, boolean help) { }
}
