package io.github.pickleflow.gherkin.syntax;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Computes surgical {@link TextEdit}s for cross-file renames of {@code @Meta} tag names and attribute names in
 * Extended Gherkin documents.
 *
 * @since 0.1.0
 */
public final class TagRenames {

    private TagRenames() {}

    /**
     * Returns edits renaming every tag matching {@code oldTagName} (ignoring leading {@code @} and case) in
     * {@code tree} to {@code newTagName}.
     *
     * @param tree       a syntax tree
     * @param oldTagName previous tag name, with or without {@code @}
     * @param newTagName replacement tag name, with or without {@code @}
     * @return non-overlapping edits in document order
     */
    public static List<TextEdit> renameTag(SyntaxTree tree, String oldTagName, String newTagName) {
        Objects.requireNonNull(tree, "tree");
        String oldClean = stripAt(Objects.requireNonNull(oldTagName, "oldTagName"));
        String newClean = stripAt(Objects.requireNonNull(newTagName, "newTagName"));
        if (oldClean.isEmpty() || newClean.isEmpty()) {
            throw new IllegalArgumentException("Tag names must not be blank");
        }
        List<TextEdit> edits = new ArrayList<>();
        collectTagRenames(tree.root(), oldClean, "@" + newClean, edits);
        edits.sort(Comparator.comparingInt(TextEdit::offset));
        return List.copyOf(edits);
    }

    /**
     * Returns edits renaming every explicit {@code oldAttribute} key inside tags matching {@code tagName}
     * (ignoring leading {@code @} and case) to {@code newAttribute}.
     *
     * @param tree         a syntax tree
     * @param tagName      target tag name, with or without {@code @}
     * @param oldAttribute previous attribute key
     * @param newAttribute replacement attribute key
     * @return non-overlapping edits in document order
     */
    public static List<TextEdit> renameAttribute(SyntaxTree tree,
                                                 String tagName,
                                                 String oldAttribute,
                                                 String newAttribute) {
        Objects.requireNonNull(tree, "tree");
        String tagClean = stripAt(Objects.requireNonNull(tagName, "tagName"));
        String oldKey = Objects.requireNonNull(oldAttribute, "oldAttribute").strip();
        String newKey = Objects.requireNonNull(newAttribute, "newAttribute").strip();
        if (tagClean.isEmpty() || oldKey.isEmpty() || newKey.isEmpty()) {
            throw new IllegalArgumentException("Tag and attribute names must not be blank");
        }
        List<TextEdit> edits = new ArrayList<>();
        collectAttributeRenames(tree.root(), tagClean, oldKey, newKey, edits);
        edits.sort(Comparator.comparingInt(TextEdit::offset));
        return List.copyOf(edits);
    }

    private static void collectTagRenames(SyntaxNode node, String oldName, String replacement, List<TextEdit> edits) {
        if (node.kind() == NodeKind.TAG) {
            SyntaxToken tagToken = node.token(TokenKind.TAG);
            if (tagToken != null && tagToken.text().length() > 1
                    && tagToken.text().substring(1).equalsIgnoreCase(oldName)) {
                edits.add(TextEdit.replace(tagToken.offset(), tagToken.end(), replacement));
            }
            return;
        }
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxNode inner) {
                collectTagRenames(inner, oldName, replacement, edits);
            }
        }
    }

    private static void collectAttributeRenames(SyntaxNode node,
                                                String tagName,
                                                String oldKey,
                                                String newKey,
                                                List<TextEdit> edits) {
        if (node.kind() == NodeKind.TAG) {
            SyntaxToken tagToken = node.token(TokenKind.TAG);
            if (tagToken == null || tagToken.text().length() <= 1
                    || !tagToken.text().substring(1).equalsIgnoreCase(tagName)) {
                return;
            }
            SyntaxNode arguments = node.node(NodeKind.ARGUMENTS);
            if (arguments != null) {
                for (SyntaxNode attr : arguments.nodes(NodeKind.ATTRIBUTE)) {
                    SyntaxToken key = attr.token(TokenKind.WORD);
                    if (key != null && attr.token(TokenKind.EQUALS) != null && key.text().equals(oldKey)) {
                        edits.add(TextEdit.replace(key.offset(), key.end(), newKey));
                    }
                }
            }
            return;
        }
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxNode inner) {
                collectAttributeRenames(inner, tagName, oldKey, newKey, edits);
            }
        }
    }

    private static String stripAt(String name) {
        String trimmed = name.strip();
        return trimmed.startsWith("@") ? trimmed.substring(1).strip() : trimmed;
    }
}
