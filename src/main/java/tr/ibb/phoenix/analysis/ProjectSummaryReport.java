package tr.ibb.phoenix.analysis;

import java.util.List;

/** Summarizes compilation coverage, unresolved libraries and remaining manual work. */
public record ProjectSummaryReport(
        int totalClasses,
        int compiledClasses,
        List<String> compiledClassNames,
        List<String> classesNotCompiled,
        List<String> librariesNotFound,
        List<String> librariesUnverified,
        List<ManualReviewItem> manualActions,
        MavenBuildStatus buildStatus) {

    public ProjectSummaryReport {
        compiledClassNames = List.copyOf(compiledClassNames);
        classesNotCompiled = List.copyOf(classesNotCompiled);
        librariesNotFound = List.copyOf(librariesNotFound);
        librariesUnverified = List.copyOf(librariesUnverified);
        manualActions = List.copyOf(manualActions);
    }

    /** Produces a concise Turkish summary that can be read without opening JSON. */
    public String toMarkdown() {
        StringBuilder markdown = new StringBuilder("# Derleme özeti\n\n");
        markdown.append("- Derleme durumu: `").append(buildStatus).append("`\n");
        markdown.append("- JAR'daki sınıf sayısı: ").append(totalClasses).append("\n");
        markdown.append("- Derlenen sınıf sayısı: ").append(compiledClasses).append("\n");
        markdown.append("- **").append(totalClasses).append(" sınıf bulundu; ")
                .append(compiledClasses).append(" tanesi derlendi.**\n");

        appendList(markdown, "Derlenen sınıflar", compiledClassNames);
        appendList(markdown, "Derlenemeyen sınıflar", classesNotCompiled);
        appendList(markdown, "Artifactory'de bulunamayan kütüphaneler", librariesNotFound);
        appendList(markdown, "Durumu doğrulanamayan kütüphaneler", librariesUnverified);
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
