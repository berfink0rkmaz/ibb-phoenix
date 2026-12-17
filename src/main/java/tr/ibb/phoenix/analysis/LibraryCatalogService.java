package tr.ibb.phoenix.analysis;

import org.springframework.stereotype.Component;
import tr.ibb.phoenix.archive.NestedJarLibraryScanner;
import tr.ibb.phoenix.archive.NestedLibraryMetadata;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/** Runs the package scan, nested-library scan, repository checks and final merge. */
@Component
public class LibraryCatalogService implements LibraryCatalogProvider {
    private final NestedJarLibraryScanner libraryScanner;
    private final MavenArtifactRepositoryVerifier repositoryVerifier;
    private final LibraryListMerger libraryListMerger;
    private final KnownLibraryCoordinateMapper coordinateMapper;

    public LibraryCatalogService(
            NestedJarLibraryScanner libraryScanner,
            MavenArtifactRepositoryVerifier repositoryVerifier,
            LibraryListMerger libraryListMerger,
            KnownLibraryCoordinateMapper coordinateMapper) {
        this.libraryScanner = libraryScanner;
        this.repositoryVerifier = repositoryVerifier;
        this.libraryListMerger = libraryListMerger;
        this.coordinateMapper = coordinateMapper;
    }

    /** Returns package matches and their verified merge with libraries found in the JAR. */
    @Override
    public LibraryCatalogResult listLibraries(Path jarPath, Collection<String> referencedPackages)
            throws IOException {
        List<NestedLibraryMetadata> libraries = libraryScanner.scan(jarPath);
        List<PackageLibraryMatch> packageMatches = coordinateMapper.mapPackages(referencedPackages);
        List<ArtifactVerificationResult> checks = repositoryVerifier.verify(libraries);
        List<LibraryCatalogEntry> merged = libraryListMerger.merge(libraries, packageMatches, checks);
        return new LibraryCatalogResult(packageMatches, merged);
    }
}
