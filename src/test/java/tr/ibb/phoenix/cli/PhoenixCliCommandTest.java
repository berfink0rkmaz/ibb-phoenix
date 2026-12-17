package tr.ibb.phoenix.cli;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhoenixCliCommandTest {
    @Test
    void parsesJarAndOutputDirectory() {
        PhoenixCliCommand.Request request = PhoenixCliCommand.parse(
                new String[]{"input.jar", "--output", "./project"});

        assertEquals(Path.of("input.jar"), request.inputJar());
        assertEquals(Path.of("./project"), request.outputDirectory());
        assertTrue(!request.help());
    }

    @Test
    void supportsOutputEqualsSyntaxAndSpringSettings() {
        PhoenixCliCommand.Request request = PhoenixCliCommand.parse(new String[]{
                "--phoenix.decompiler=cfr", "input.jar", "--output=./project"});

        assertEquals(Path.of("input.jar"), request.inputJar());
        assertEquals(Path.of("./project"), request.outputDirectory());
    }

    @Test
    void showsHelpWhenRequestedOrNoArgumentsAreProvided() {
        assertTrue(PhoenixCliCommand.parse(new String[0]).help());
        assertTrue(PhoenixCliCommand.parse(new String[]{"--help"}).help());
        assertTrue(PhoenixCliCommand.helpText().contains("Usage: ibb-phoenix <input.jar> --output <directory>"));
    }

    @Test
    void rejectsMissingOutputAndUnknownOptions() {
        assertThrows(IllegalArgumentException.class,
                () -> PhoenixCliCommand.parse(new String[]{"input.jar"}));
        assertThrows(IllegalArgumentException.class,
                () -> PhoenixCliCommand.parse(new String[]{"input.jar", "--output"}));
        assertThrows(IllegalArgumentException.class,
                () -> PhoenixCliCommand.parse(new String[]{"input.jar", "--unexpected"}));
    }

    @Test
    void rejectsSpringSettingsWithoutEqualsSign() {
        assertThrows(IllegalArgumentException.class, () -> PhoenixCliCommand.parse(new String[]{
                "input.jar", "--output", "./project", "--phoenix.decompiler", "cfr"}));
    }
}
