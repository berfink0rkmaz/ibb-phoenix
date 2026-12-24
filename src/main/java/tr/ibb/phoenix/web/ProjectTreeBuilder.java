package tr.ibb.phoenix.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Builds the Octotree-style file tree of a generated project: folders first, then files,
 * each sorted by name, with error and warning counts added up from the files below.
 */
public final class ProjectTreeBuilder {
    /** Maven's build output is not part of the recovered sources. */
    private static final Set<String> SKIPPED_FOLDERS = Set.of("target", ".git");

    /**
     * One folder or file.
     *
     * @param name     what the tree shows; a compacted folder chain reads "com/acme/app"
     * @param path     path from the project folder with '/' separators, "" for the root
     * @param errors   javac errors in this file, or in all files below this folder
     * @param warnings decompiler warnings, counted the same way
     */
    public record TreeNode(
            String name,
            String path,
            boolean directory,
            int errors,
            int warnings,
            List<TreeNode> children) {
        public TreeNode {
            children = List.copyOf(children);
        }
    }

    private static final Comparator<TreeNode> ORDER = Comparator
            .comparing((TreeNode node) -> !node.directory())
            .thenComparing(TreeNode::name, String.CASE_INSENSITIVE_ORDER);

    private ProjectTreeBuilder() {
    }

    /**
     * @param compact merge folders that hold exactly one sub-folder and nothing else, so
     *                "src/main/java/com/acme" becomes one row instead of five
     */
    public static TreeNode build(Path projectRoot, FileMarkers markers, boolean compact) throws IOException {
        Path root = projectRoot.toAbsolutePath().normalize();
        TreeNode tree = folder(root, root, markers);
        return compact ? compactChildren(tree) : tree;
    }

    private static TreeNode folder(Path root, Path folder, FileMarkers markers) throws IOException {
        List<TreeNode> children = new ArrayList<>();
        try (Stream<Path> entries = Files.list(folder)) {
            for (Path entry : (Iterable<Path>) entries::iterator) {
                // Symbolic links are left out so the tree can never point outside the project.
                if (Files.isSymbolicLink(entry)) {
                    continue;
                }
                String name = entry.getFileName().toString();
                if (Files.isDirectory(entry)) {
                    if (!SKIPPED_FOLDERS.contains(name)) {
                        children.add(folder(root, entry, markers));
                    }
                } else if (Files.isRegularFile(entry)) {
                    String path = relative(root, entry);
                    children.add(new TreeNode(name, path, false,
                            markers.errorsOf(path), markers.warningsOf(path), List.of()));
                }
            }
        }
        children.sort(ORDER);
        int errors = children.stream().mapToInt(TreeNode::errors).sum();
        int warnings = children.stream().mapToInt(TreeNode::warnings).sum();
        String name = folder.equals(root) ? "" : folder.getFileName().toString();
        return new TreeNode(name, relative(root, folder), true, errors, warnings, children);
    }

    private static TreeNode compactChildren(TreeNode node) {
        if (!node.directory()) {
            return node;
        }
        List<TreeNode> children = node.children().stream()
                .map(ProjectTreeBuilder::compactChain)
                .map(ProjectTreeBuilder::compactChildren)
                .toList();
        return new TreeNode(node.name(), node.path(), true, node.errors(), node.warnings(), children);
    }

    /** Follows a folder down while it holds only one sub-folder, joining the names. */
    private static TreeNode compactChain(TreeNode node) {
        if (!node.directory()) {
            return node;
        }
        String name = node.name();
        TreeNode current = node;
        while (current.children().size() == 1 && current.children().getFirst().directory()) {
            current = current.children().getFirst();
            name = name + "/" + current.name();
        }
        return new TreeNode(name, current.path(), true, current.errors(), current.warnings(), current.children());
    }

    private static String relative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }
}
