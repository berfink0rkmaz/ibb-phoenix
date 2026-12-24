package tr.ibb.phoenix.decompile;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DecompilerSelectorTest {
    private final DecompilerSelector selector = new DecompilerSelector(
            List.of(new CfrDecompiler(), new VineflowerDecompiler()), "cfr");

    @Test
    void findsEngineByNameIgnoringCaseAndSpaces() {
        assertEquals("CFR", selector.getDecompiler("cfr").getName());
        assertEquals("Vineflower", selector.getDecompiler(" VineFlower ").getName());
    }

    @Test
    void rejectsUnknownEngineName() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> selector.getDecompiler("procyon"));
        assertEquals("Unknown decompiler 'procyon'. Available decompilers: [CFR, Vineflower]", error.getMessage());
    }

    @Test
    void listsAvailableEnginesSorted() {
        assertEquals(List.of("CFR", "Vineflower"), selector.availableNames());
    }
}
