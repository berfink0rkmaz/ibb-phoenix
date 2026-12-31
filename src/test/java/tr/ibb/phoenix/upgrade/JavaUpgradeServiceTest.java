package tr.ibb.phoenix.upgrade;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaUpgradeServiceTest {
    @TempDir
    Path workDirectory;

    @Test
    void finishesWithTheEmptyRuleSet() {
        UpgradeJob job = job();

        new JavaUpgradeService(RuleRegistry.standard()).run(job, 8, 21);

        assertEquals(UpgradeState.READY, job.state());
        assertEquals(8, job.sourceJavaVersion());
        assertEquals(21, job.targetJavaVersion());
        assertTrue(job.appliedNotes().isEmpty());
        assertTrue(job.manualReviewNotes().isEmpty());
    }

    @Test
    void runsStepRulesInTheirStepThenConversionRulesOnce() {
        List<String> calls = new ArrayList<>();
        RuleRegistry rules = new RuleRegistry(
                Map.of(new UpgradeStep(17, 11), List.of(rule("record", calls)),
                        new UpgradeStep(11, 8), List.of(rule("var", calls)),
                        new UpgradeStep(8, 11), List.of(rule("JAXB", calls))),
                List.of(rule("genel", calls), rule("pom", calls)));
        UpgradeJob job = job();

        new JavaUpgradeService(rules).run(job, 21, 8);

        assertEquals(List.of("record 17→11 21→8", "var 11→8 21→8", "genel - 21→8", "pom - 21→8"), calls,
                "the upward 8→11 rule does not run; conversion rules run once, pom last");
        assertEquals(UpgradeState.READY, job.state());
        assertEquals(4, job.appliedNotes().size());
        assertEquals("17→11", job.appliedNotes().get(0).step());
        assertNull(job.appliedNotes().get(3).step());
        assertEquals("pom", job.appliedNotes().get(3).rule());
    }

    @Test
    void stopsAndKeepsWhatWasCollectedWhenARuleFails() {
        List<String> calls = new ArrayList<>();
        UpgradeRule failing = new UpgradeRule() {
            @Override
            public String name() {
                return "JAXB bağımlılıkları";
            }

            @Override
            public RuleResult apply(UpgradeContext context) {
                throw new IllegalStateException("pom.xml okunamadı");
            }
        };
        RuleRegistry rules = new RuleRegistry(
                Map.of(new UpgradeStep(8, 11), List.of(rule("önce", calls), failing),
                        new UpgradeStep(11, 17), List.of(rule("sonra", calls))),
                List.of(rule("pom", calls)));
        UpgradeJob job = job();

        new JavaUpgradeService(rules).run(job, 8, 17);

        assertEquals(UpgradeState.FAILED, job.state());
        assertEquals("8→11 adımında 'JAXB bağımlılıkları' kuralı hata verdi: pom.xml okunamadı", job.error());
        assertEquals(List.of("önce 8→11 8→17"), calls, "nothing runs after the failing rule");
        assertEquals(1, job.appliedNotes().size(), "notes collected before the failure are kept");
    }

    @Test
    void namesAFailingConversionRule() {
        UpgradeRule failing = new UpgradeRule() {
            @Override
            public String name() {
                return "pom hedef sürümü";
            }

            @Override
            public RuleResult apply(UpgradeContext context) throws java.io.IOException {
                throw new java.io.IOException("disk dolu");
            }
        };
        UpgradeJob job = job();

        new JavaUpgradeService(new RuleRegistry(Map.of(), List.of(failing))).run(job, 11, 17);

        assertEquals("'pom hedef sürümü' dönüşüm kuralı hata verdi: disk dolu", job.error());
    }

    @Test
    void addsUnreadableSourcesToManualReview() throws Exception {
        UpgradeJob job = job();
        Path broken = job.afterDirectory().resolve("src/main/java/a/Broken.java");
        Files.createDirectories(broken.getParent());
        Files.writeString(broken, "class Broken {");
        UpgradeRule reader = new UpgradeRule() {
            @Override
            public String name() {
                return "okuyucu";
            }

            @Override
            public RuleResult apply(UpgradeContext context) throws java.io.IOException {
                for (Path file : context.sources().files()) {
                    context.sources().parse(file);
                }
                return RuleResult.empty();
            }
        };

        new JavaUpgradeService(new RuleRegistry(Map.of(new UpgradeStep(8, 11), List.of(reader)), List.of()))
                .run(job, 8, 11);

        assertEquals(UpgradeState.READY, job.state(), "an unreadable file does not stop the conversion");
        assertEquals(1, job.manualReviewNotes().size());
        assertEquals("src/main/java/a/Broken.java", job.manualReviewNotes().get(0).file());
    }

    @Test
    void leavesTheJobUntouchedForAnInvalidPlan() {
        UpgradeJob job = job();
        JavaUpgradeService service = new JavaUpgradeService(RuleRegistry.standard());

        assertThrows(IllegalArgumentException.class, () -> service.run(job, 17, 17));
        assertThrows(IllegalArgumentException.class, () -> service.run(job, 15, 21));

        assertEquals(UpgradeState.NONE, job.state(), "the user can fix the choice and start the same job");
        service.run(job, 17, 21);
        assertEquals(UpgradeState.READY, job.state());
    }

    /** Records "name step source→target" and leaves a note. */
    private static UpgradeRule rule(String name, List<String> calls) {
        return new UpgradeRule() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public RuleResult apply(UpgradeContext context) {
                calls.add(name + " " + (context.step() == null ? "-" : context.step()) + " "
                        + context.source() + "→" + context.target());
                return new RuleResult(List.of(context.note(null, null, name + " çalıştı")), List.of());
            }
        };
    }

    private UpgradeJob job() {
        return new UpgradeJob("up-1", "demo.zip", null, workDirectory, Clock.systemUTC());
    }
}
