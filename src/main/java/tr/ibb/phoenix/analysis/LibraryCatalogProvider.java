package tr.ibb.phoenix.analysis;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;

/** Supplies independent package matches and the merged dependency catalog. */
@FunctionalInterface
public interface LibraryCatalogProvider {
    LibraryCatalogResult listLibraries(Path jarPath, Collection<String> referencedPackages) throws IOException;
}
