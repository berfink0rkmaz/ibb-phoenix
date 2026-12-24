package tr.ibb.phoenix.decompile;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Selects a configured decompiler from the available engines.
 */
@Component
public class DecompilerSelector {
    public static final String DEFAULT_PROPERTY = "$" + "{phoenix.decompiler:cfr}";

    private final Map<String, Decompiler> decompilers;
    private final String selectedName;

    public DecompilerSelector(
            List<Decompiler> decompilers,
            @Value(DEFAULT_PROPERTY) String selectedName) {
        Objects.requireNonNull(decompilers, "decompilers must not be null");
        this.selectedName = Objects.requireNonNull(
                selectedName, "selectedName must not be null");
        Map<String, Decompiler> byName = new TreeMap<>();
        for (Decompiler decompiler : decompilers) {
            byName.put(normalize(decompiler.getName()), decompiler);
        }
        this.decompilers = Map.copyOf(byName);
    }

    /** Returns the engine selected by the phoenix.decompiler setting. */
    public Decompiler getSelectedDecompiler() {
        Decompiler selected = decompilers.get(normalize(selectedName));
        if (selected == null) {
            throw new IllegalStateException(
                    "Unknown decompiler '" + selectedName
                            + "'. Available decompilers: "
                            + availableNames());
        }
        return selected;
    }

    /**
     * Returns the engine with the given name, ignoring case and surrounding spaces,
     * for example "cfr" or "Vineflower". Used when the user picks the engine per job.
     */
    public Decompiler getDecompiler(String name) {
        Objects.requireNonNull(name, "name must not be null");
        Decompiler decompiler = decompilers.get(normalize(name));
        if (decompiler == null) {
            throw new IllegalArgumentException(
                    "Unknown decompiler '" + name + "'. Available decompilers: " + availableNames());
        }
        return decompiler;
    }

    /** Display names of all engines, sorted, for example [CFR, Vineflower]. */
    public List<String> availableNames() {
        return decompilers.values().stream()
                .map(Decompiler::getName)
                .sorted()
                .toList();
    }

    private static String normalize(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
