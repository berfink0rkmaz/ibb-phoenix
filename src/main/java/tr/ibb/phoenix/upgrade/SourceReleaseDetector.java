package tr.ibb.phoenix.upgrade;

import tr.ibb.phoenix.analysis.MavenPomGenerator;
import tr.ibb.phoenix.analysis.MavenPomGenerator.DeclaredJavaLevel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Reads the Java release of a project from its root pom.xml, with the same rules the recovery
 * uses for the original pom ({@link MavenPomGenerator#declaredJavaLevel(byte[], byte[])}):
 * {@code maven.compiler.release}, {@code java.version}, {@code maven.compiler.target},
 * {@code maven.compiler.source}, then the maven-compiler-plugin's {@code release}, {@code target},
 * {@code source}; "1.8" counts as 8. When the root pom states nothing, a parent pom inside the
 * project is read too. Modules are not read. Nothing is guessed: when no value is found, the user
 * picks the release on the page.
 */
final class SourceReleaseDetector {
    private SourceReleaseDetector() {
    }

    static SourceRelease detect(Path projectRoot) {
        Path root = projectRoot.toAbsolutePath().normalize();
        Path pomFile = root.resolve("pom.xml");
        if (!Files.isRegularFile(pomFile)) {
            return SourceRelease.notFound("pom.xml bulunamadı");
        }
        byte[] pom;
        String parentPath;
        try {
            pom = Files.readAllBytes(pomFile);
            parentPath = MavenPomGenerator.parentRelativePath(pom);
        } catch (IOException unreadable) {
            return SourceRelease.notFound("pom.xml okunamadı (geçerli bir XML değil)");
        }
        Path parentFile = parentInsideProject(root, parentPath);
        byte[] parentPom = null;
        try {
            parentPom = parentFile == null ? null : Files.readAllBytes(parentFile);
            DeclaredJavaLevel own = MavenPomGenerator.declaredJavaLevel(pom, parentPom);
            if (own.release() != null) {
                return SourceRelease.found(own.release(), "pom.xml, " + own.declaredIn());
            }
            if (own.declaredIn() != null) {
                return SourceRelease.notFound("pom.xml'deki " + own.declaredIn()
                        + " değeri çözülemedi (tanımsız bir ${...} değişkeni kullanıyor veya sayı değil)");
            }
        } catch (IOException unreadableParent) {
            return SourceRelease.notFound("parent pom.xml okunamadı (geçerli bir XML değil)");
        }
        if (parentPom != null) {
            try {
                DeclaredJavaLevel inherited = MavenPomGenerator.declaredJavaLevel(parentPom, null);
                if (inherited.release() != null) {
                    return SourceRelease.found(inherited.release(), "parent pom.xml, " + inherited.declaredIn());
                }
                if (inherited.declaredIn() != null) {
                    return SourceRelease.notFound("parent pom.xml'deki " + inherited.declaredIn()
                            + " değeri çözülemedi (tanımsız bir ${...} değişkeni kullanıyor veya sayı değil)");
                }
            } catch (IOException unreadableParent) {
                return SourceRelease.notFound("parent pom.xml okunamadı (geçerli bir XML değil)");
            }
            return SourceRelease.notFound("Java sürümü ne pom.xml'de ne de parent pom.xml'de belirtilmiş");
        }
        if (parentPath != null) {
            return SourceRelease.notFound("Java sürümü pom.xml'de belirtilmemiş; parent pom projenin içinde"
                    + " olmadığı için okunamadı (ör. spring-boot-starter-parent)");
        }
        return SourceRelease.notFound("Java sürümü pom.xml'de belirtilmemiş");
    }

    /** The parent pom file when {@code <relativePath>} points inside the project; otherwise null. */
    private static Path parentInsideProject(Path root, String relativePath) {
        if (relativePath == null || relativePath.isEmpty()) {
            return null;
        }
        try {
            Path candidate = root.resolve(relativePath).normalize();
            if (Files.isDirectory(candidate)) {
                candidate = candidate.resolve("pom.xml");
            }
            boolean inside = candidate.startsWith(root) && !candidate.equals(root.resolve("pom.xml"));
            return inside && Files.isRegularFile(candidate) ? candidate : null;
        } catch (java.nio.file.InvalidPathException badPath) {
            return null;
        }
    }
}
