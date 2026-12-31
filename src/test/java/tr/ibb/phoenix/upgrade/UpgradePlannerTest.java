package tr.ibb.phoenix.upgrade;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UpgradePlannerTest {
    @Test
    void plansThreeStepsUpFrom8To21() {
        assertEquals(List.of(new UpgradeStep(8, 11), new UpgradeStep(11, 17), new UpgradeStep(17, 21)),
                UpgradePlanner.plan(8, 21));
    }

    @Test
    void plansThreeStepsDownFrom21To8() {
        List<UpgradeStep> steps = UpgradePlanner.plan(21, 8);

        assertEquals(List.of(new UpgradeStep(21, 17), new UpgradeStep(17, 11), new UpgradeStep(11, 8)), steps);
        assertEquals("21→17", steps.get(0).toString());
    }

    @Test
    void plansOneStepBetweenNeighbours() {
        assertEquals(List.of(new UpgradeStep(11, 17)), UpgradePlanner.plan(11, 17));
        assertEquals(List.of(new UpgradeStep(25, 21)), UpgradePlanner.plan(25, 21));
    }

    @Test
    void refusesSameAndUnsupportedReleases() {
        assertEquals("Kaynak ve hedef sürüm aynı: Java 17",
                assertThrows(IllegalArgumentException.class, () -> UpgradePlanner.plan(17, 17)).getMessage());
        assertEquals("Kaynak Java sürümü desteklenmiyor: 15 (8, 11, 17, 21 veya 25 olmalı)",
                assertThrows(IllegalArgumentException.class, () -> UpgradePlanner.plan(15, 21)).getMessage());
        assertEquals("Hedef Java sürümü desteklenmiyor: 7 (8, 11, 17, 21 veya 25 olmalı)",
                assertThrows(IllegalArgumentException.class, () -> UpgradePlanner.plan(11, 7)).getMessage());
    }
}
