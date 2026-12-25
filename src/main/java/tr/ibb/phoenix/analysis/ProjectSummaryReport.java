package tr.ibb.phoenix.analysis;

import java.util.List;

/**
 * Summarizes compilation coverage, unresolved libraries and remaining manual work.
 * {@code compiledClasses} counts classes without compiler errors: after a successful build these
 * are the compiled classes, after a failed build the classes whose source file had no error.
 */
public record ProjectSummaryReport(
        int totalClasses,
        int compiledClasses,
        List<String> compiledClassNames,
        List<String> classesNotCompiled,
        List<String> librariesNotFound,
        List<String> librariesUnverified,
        List<ManualReviewItem> manualActions,
        MavenBuildStatus buildStatus,
        String compilationSummary,
        List<String> librariesWithCompletedVersion,
        String pomSource,
        String buildJdk) {

    /** Creates a report that does not say which JDK compiled the project. */
    public ProjectSummaryReport(
            int totalClasses, int compiledClasses, List<String> compiledClassNames,
            List<String> classesNotCompiled, List<String> librariesNotFound, List<String> librariesUnverified,
            List<ManualReviewItem> manualActions, MavenBuildStatus buildStatus, String compilationSummary,
            List<String> librariesWithCompletedVersion, String pomSource) {
        this(totalClasses, compiledClasses, compiledClassNames, classesNotCompiled, librariesNotFound,
                librariesUnverified, manualActions, buildStatus, compilationSummary, librariesWithCompletedVersion,
                pomSource, null);
    }

    /** Creates a report that does not say where pom.xml came from. */
    public ProjectSummaryReport(
            int totalClasses, int compiledClasses, List<String> compiledClassNames,
            List<String> classesNotCompiled, List<String> librariesNotFound, List<String> librariesUnverified,
            List<ManualReviewItem> manualActions, MavenBuildStatus buildStatus, String compilationSummary,
            List<String> librariesWithCompletedVersion) {
        this(totalClasses, compiledClasses, compiledClassNames, classesNotCompiled, librariesNotFound,
                librariesUnverified, manualActions, buildStatus, compilationSummary, librariesWithCompletedVersion,
                null);
    }

    /** Creates a report in which no library version was completed from outside its own JAR. */
    public ProjectSummaryReport(
            int totalClasses, int compiledClasses, List<String> compiledClassNames,
            List<String> classesNotCompiled, List<String> librariesNotFound, List<String> librariesUnverified,
            List<ManualReviewItem> manualActions, MavenBuildStatus buildStatus, String compilationSummary) {
        this(totalClasses, compiledClasses, compiledClassNames, classesNotCompiled, librariesNotFound,
                librariesUnverified, manualActions, buildStatus, compilationSummary, List.of());
    }

    public ProjectSummaryReport {
        compiledClassNames = List.copyOf(compiledClassNames);
        classesNotCompiled = List.copyOf(classesNotCompiled);
        librariesNotFound = List.copyOf(librariesNotFound);
        librariesUnverified = List.copyOf(librariesUnverified);
        manualActions = List.copyOf(manualActions);
        librariesWithCompletedVersion = List.copyOf(librariesWithCompletedVersion);
    }

    /** Produces a concise Turkish summary that can be read without opening JSON. */
    public String toMarkdown() {
        StringBuilder markdown = new StringBuilder("# Derleme özeti\n\n");
        markdown.append("- Derleme durumu: `").append(buildStatus).append("`\n");
        markdown.append("- JAR'daki sınıf sayısı: ").append(totalClasses).append("\n");
        markdown.append("- Derleme hatası olmayan sınıf sayısı: ").append(compiledClasses).append("\n");
        if (pomSource != null) {
            markdown.append("- pom.xml kaynağı: ").append(pomSource).append("\n");
        }
        if (buildJdk != null) {
            markdown.append("- Derleme JDK'sı: ").append(buildJdk).append("\n");
        }
        markdown.append("- **").append(compilationSummary).append("**\n");

        appendList(markdown, "Derleme hatası olmayan sınıflar", compiledClassNames);
        appendList(markdown, "Derlenemeyen sınıflar", classesNotCompiled);
        appendList(markdown, "Artifactory'de bulunamayan kütüphaneler", librariesNotFound);
        appendList(markdown, "Durumu doğrulanamayan kütüphaneler", librariesUnverified);
        appendList(markdown, "Sürümü pom.xml, Class-Path veya BOM'dan tamamlanan kütüphaneler",
                librariesWithCompletedVersion);
        markdown.append("\n## Elle incelenmesi gerekenler\n");
        if (manualActions.isEmpty()) {
            markdown.append("\nYok.\n");
        } else {
            for (ManualReviewItem action : manualActions) {
                markdown.append("\n- `").append(action.item()).append("`: ")
                        .append(action.reason()).append('\n');
            }
        }
        return markdown.toString();
    }

    private static void appendList(StringBuilder markdown, String heading, List<String> values) {
        markdown.append("\n## ").append(heading).append('\n');
        if (values.isEmpty()) {
            markdown.append("\nYok.\n");
            return;
        }
        for (String value : values) {
            markdown.append("\n- ").append(value).append('\n');
        }
    }

}
