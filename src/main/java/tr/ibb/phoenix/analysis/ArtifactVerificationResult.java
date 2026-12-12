package tr.ibb.phoenix.analysis;

import tr.ibb.phoenix.archive.NestedLibraryMetadata;

/**
 * Stores the repository check result and the URL that was checked.
 */
public record ArtifactVerificationResult(
        NestedLibraryMetadata library,
        LibraryCoordinate coordinate,
        ArtifactPresence presence,
        String checkedUrl,
        String detail) {
}
