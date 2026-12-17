package tr.ibb.phoenix.cli;

import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import tr.ibb.phoenix.analysis.RecoveredProjectGenerator;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PhoenixCliRunnerTest {
    private final RecoveredProjectGenerator generator = mock(RecoveredProjectGenerator.class);
    private final PhoenixCliRunner runner = new PhoenixCliRunner(generator);

    @Test
    void helpExitsWithZeroWithoutGeneratingAProject() throws Exception {
        runner.run(new DefaultApplicationArguments("--help"));

        assertEquals(0, runner.getExitCode());
        verify(generator, never()).generate(any(), any());
    }

    @Test
    void invalidArgumentsExitWithTwo() throws Exception {
        runner.run(new DefaultApplicationArguments("input.jar"));

        assertEquals(2, runner.getExitCode());
        verify(generator, never()).generate(any(), any());
    }

    @Test
    void generationFailureExitsWithOne() throws Exception {
        when(generator.generate(any(), any())).thenThrow(new IOException("Output directory is not empty"));

        runner.run(new DefaultApplicationArguments("input.jar", "--output", "./project"));

        assertEquals(1, runner.getExitCode());
        verify(generator).generate(Path.of("input.jar"), Path.of("./project"));
    }
}
