package tr.ibb.phoenix.analysis;

import java.util.List;

/**
 * Groups package names that matched one known library family.
 */
public record DetectedLibrary(String name, List<String> matchedPackages) {
    public DetectedLibrary {
        matchedPackages = List.copyOf(matchedPackages);
    }
}
