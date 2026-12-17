package tr.ibb.phoenix.analysis;

import java.util.List;

/** Holds the independent package matches and their merged dependency catalog. */
public record LibraryCatalogResult(
        List<PackageLibraryMatch> packageMatches,
        List<LibraryCatalogEntry> mergedLibraries) {
    public LibraryCatalogResult {
        packageMatches = List.copyOf(packageMatches);
        mergedLibraries = List.copyOf(mergedLibraries);
    }
}
