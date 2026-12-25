package tr.ibb.phoenix.analysis;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Picks the JDK that matches the Java level of the recovered project. Maven reads the level from
 * pom.xml but compiles with whatever JDK JAVA_HOME points to; so JAVA_HOME is set to the JDK of
 * the same version. The JDKs live in the folders of {@code phoenix.jdks.dir} (comma separated),
 * one JDK per subfolder. The version of each JDK is read from its {@code release} file, so the
 * folder names do not matter (without a release file, {@code bin/java -version} is asked); macOS
 * {@code Contents/Home} layouts are recognized.
 */
@Component
public class JdkLocator {
    private static final Pattern JAVA_VERSION = Pattern.compile("^JAVA_VERSION=\"?([^\"]+)\"?\\s*$");

    /** A JDK found in the folder: its home and its feature version (8 for 1.8.0_504). */
    record InstalledJdk(Path home, int version) { }

    private final List<Path> folders;
    private final Path ownJavaHome;
    private final int ownVersion;

    @Autowired
    public JdkLocator(@Value("${phoenix.jdks.dir:}") String folders) {
        this(folders, Path.of(System.getProperty("java.home")), Runtime.version().feature());
    }

    JdkLocator(String folders, Path ownJavaHome, int ownVersion) {
        this.folders = folders == null ? List.of() : Arrays.stream(folders.split(","))
                .map(String::trim).filter(folder -> !folder.isEmpty())
                .map(folder -> Path.of(folder.startsWith("~/")
                        ? System.getProperty("user.home") + folder.substring(1) : folder))
                .toList();
        this.ownJavaHome = ownJavaHome.toAbsolutePath().normalize();
        this.ownVersion = ownVersion;
    }

    /** No JDK folder: Maven always gets the JDK the tool runs on. */
    public static JdkLocator toolJdkOnly() {
        return new JdkLocator("");
    }

    /** The JDKs in the folders, read again on every call so newly added JDKs need no restart. */
    List<InstalledJdk> installed() {
        List<InstalledJdk> found = new ArrayList<>();
        for (Path folder : folders) {
            if (!Files.isDirectory(folder)) {
                continue;
            }
            try (Stream<Path> children = Files.list(folder)) {
                children.sorted().forEach(child -> jdkAt(child).ifPresent(found::add));
            } catch (IOException unreadable) {
                // A folder that cannot be listed simply offers no JDK.
            }
        }
        return found;
    }

    /** Chooses the JDK for a project whose pom (or bytecode) asks for Java {@code release}. */
    public BuildJdk select(int release) {
        return select(release, false);
    }

    /**
     * Chooses the JDK for the project in {@code projectDirectory}, whose pom (or bytecode) asks for
     * Java {@code release}. See {@link #usesReleaseFlag(Path)} for why the pom is looked at.
     */
    public BuildJdk select(int release, Path projectDirectory) {
        return select(release, usesReleaseFlag(projectDirectory.resolve("pom.xml")));
    }

    /**
     * @param usesReleaseFlag the pom compiles with {@code --release}; javac 8 does not know that
     *                        option, so a Java 8 project with it needs JDK 9 or newer (the
     *                        original developer built it that way, too)
     */
    BuildJdk select(int release, boolean usesReleaseFlag) {
        List<InstalledJdk> jdks = installed();
        boolean java8CannotBeUsed = usesReleaseFlag && release <= 8;
        Optional<InstalledJdk> exact = java8CannotBeUsed ? Optional.empty()
                : jdks.stream().filter(jdk -> jdk.version() == release).findFirst();
        if (exact.isPresent()) {
            return new BuildJdk(exact.get().home(),
                    "Java " + release + " (pom: Java " + release + ", " + exact.get().home() + ")");
        }
        int lowestUsable = java8CannotBeUsed ? 9 : release + 1;
        Optional<InstalledJdk> higher = jdks.stream().filter(jdk -> jdk.version() >= lowestUsable)
                .min(Comparator.comparingInt(InstalledJdk::version));
        if (higher.isPresent()) {
            String why = java8CannotBeUsed
                    ? "pom --release kullanıyor ve JDK 8'in javac'ı bu seçeneği tanımıyor"
                    : "Java " + release + " JDK'sı yok";
            return new BuildJdk(higher.get().home(), "Java " + higher.get().version() + " (pom: Java " + release
                    + "; " + why + ", bir üst sürüm kullanıldı: " + higher.get().home() + ")");
        }
        String reason = folders.isEmpty()
                ? "phoenix.jdks.dir ayarlı değil"
                : "phoenix.jdks.dir içinde Java " + release + " veya daha yeni bir JDK yok";
        if (hasJavac(ownJavaHome)) {
            String warning = release > ownVersion
                    ? "; proje daha yeni bir Java istediği için derleme başarısız olabilir" : "";
            return new BuildJdk(ownJavaHome, "Java " + ownVersion + " (pom: Java " + release + "; " + reason
                    + ", aracın kendi JDK'sı kullanıldı: " + ownJavaHome + warning + ")");
        }
        return new BuildJdk(null, "kullanıcının JAVA_HOME'u (pom: Java " + release + "; " + reason
                + " ve araç javac içermeyen bir Java ile çalışıyor)");
    }

    /**
     * Whether the project's own pom sets {@code maven.compiler.release} or a compiler
     * {@code <release>}. A level set only in a parent pom is not seen.
     */
    static boolean usesReleaseFlag(Path pomFile) {
        try {
            String pom = Files.readString(pomFile);
            return pom.contains("<maven.compiler.release>") || pom.contains("<release>");
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
    }

    private static Optional<InstalledJdk> jdkAt(Path child) {
        for (Path home : List.of(child, child.resolve("Contents/Home"))) {
            if (!hasJavac(home)) {
                continue;
            }
            Path release = home.resolve("release");
            // Some JDK 8 packages (for example Linux distribution packages) have no release file;
            // then the JDK's own java tells its version.
            Integer version = Files.isRegularFile(release) ? versionOf(release) : versionFromJava(home);
            if (version != null) {
                return Optional.of(new InstalledJdk(home.toAbsolutePath().normalize(), version));
            }
        }
        return Optional.empty();
    }

    private static final Pattern JAVA_VERSION_OUTPUT = Pattern.compile("version \"([^\"]+)\"");

    /** Runs {@code bin/java -version} (at most 10 seconds) and reads the version it prints. */
    static Integer versionFromJava(Path home) {
        Path launcher = home.resolve("bin/java");
        if (!Files.isRegularFile(launcher)) {
            launcher = home.resolve("bin/java.exe");
        }
        if (!Files.isRegularFile(launcher)) {
            return null;
        }
        try {
            Process process = new ProcessBuilder(launcher.toString(), "-version").redirectErrorStream(true).start();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            Matcher matcher = JAVA_VERSION_OUTPUT.matcher(new String(process.getInputStream().readAllBytes()));
            return matcher.find() ? featureVersion(matcher.group(1)) : null;
        } catch (IOException exception) {
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** Reads JAVA_VERSION="17.0.12" or "1.8.0_504" from a JDK's release file. */
    static Integer versionOf(Path releaseFile) {
        try {
            for (String line : Files.readAllLines(releaseFile)) {
                Matcher matcher = JAVA_VERSION.matcher(line.trim());
                if (matcher.matches()) {
                    return featureVersion(matcher.group(1));
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
        return null;
    }

    /** "17.0.12" → 17, "1.8.0_504" → 8, "25" → 25, "21-ea" → 21. */
    static Integer featureVersion(String version) {
        String[] parts = version.trim().split("[._+-]");
        String feature = parts[0].equals("1") && parts.length > 1 ? parts[1] : parts[0];
        return feature.matches("\\d{1,3}") ? Integer.valueOf(feature) : null;
    }

    private static boolean hasJavac(Path home) {
        Path bin = home.resolve("bin");
        return Files.isRegularFile(bin.resolve("javac")) || Files.isRegularFile(bin.resolve("javac.exe"));
    }
}
