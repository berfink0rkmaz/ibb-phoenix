package tr.ibb.phoenix.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LogRedactorTest {
    @Test
    void masksTheUserAndPasswordInAUrl() {
        assertEquals("[INFO] Downloading from central: http://***@sdlc2:8282/artifactory/repo/a.pom",
                LogRedactor.redact("[INFO] Downloading from central: http://kullanici:sifre@sdlc2:8282/artifactory/repo/a.pom"));
    }

    @Test
    void masksValuesOfKeysThatNameASecret() {
        assertEquals("-Dartifactory.password=*** -Dmy.api-key=*** DB_TOKEN: ***",
                LogRedactor.redact("-Dartifactory.password=abc -Dmy.api-key=k3y DB_TOKEN: xyz"));
        assertEquals("passwd = *** secret=*** credentials=***",
                LogRedactor.redact("passwd = \"a b\" secret='c' credentials=d"));
    }

    @Test
    void masksAuthorizationHeaders() {
        assertEquals("Authorization: ***", LogRedactor.redact("Authorization: Basic dXNlcjpwYXNz"));
        assertEquals("authorization=***", LogRedactor.redact("authorization=Bearer eyJhbGciOi"));
    }

    @Test
    void leavesOrdinaryMavenLinesAlone() {
        String[] lines = {
                "[INFO] BUILD SUCCESS",
                "[ERROR] /p/src/main/java/a/TokenService.java:[12,5] cannot find symbol",
                "[INFO] Downloading from central: http://sdlc2:8282/artifactory/repo/token-bucket-1.0.pom",
                "[WARNING] Using platform encoding (UTF-8 actually) to copy filtered resources"
        };
        for (String line : lines) {
            assertEquals(line, LogRedactor.redact(line));
        }
        assertNull(LogRedactor.redact(null));
    }

    @Test
    void worksLineByLineInAWholeLog() {
        assertEquals("a\npassword=***\nb", LogRedactor.redact("a\npassword=x\nb"));
    }
}
