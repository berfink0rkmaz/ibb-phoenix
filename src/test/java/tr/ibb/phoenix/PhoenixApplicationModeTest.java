package tr.ibb.phoenix;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhoenixApplicationModeTest {
    @Test
    void startsServerOnlyWhenServerModeIsRequested() {
        assertTrue(PhoenixApplication.isServerMode(new String[]{"--phoenix.mode=server"}));
        assertTrue(PhoenixApplication.isServerMode(new String[]{"--server.port=9090", "--phoenix.mode=server"}));
        assertFalse(PhoenixApplication.isServerMode(new String[]{"input.jar", "--output", "./project"}));
        assertFalse(PhoenixApplication.isServerMode(new String[0]));
    }
}
