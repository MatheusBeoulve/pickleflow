package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.QuickFixes.Fix;
import io.github.pickleflow.gherkin.syntax.QuickFixes.Kind;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Quick fixes for the attributes of tags: adding a missing one, and renaming or removing an unknown one, with the
 * comments around them kept in place.
 */
final class AttributeFixes {

    /** How deep placeholders for nested objects go before they are left empty. */
    private static final int MAX_PLACEHOLDER_DEPTH = 4;

    private AttributeFixes() {}

    // ------------------------------------------------------------------------------------------------
    // ADD_MISSING_ATTRIBUTE
    // ------------------------------------------------------------------------------------------------

    static List<Fix> addMissingAttribute(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode tagNode = QuickFixes.findTagNode(tree, diagnostic);
        String attrName = diagnostic.arguments().get("attribute");
        if (tagNode == null || attrName == null || attrName.isEmpty()) {
            return List.of();
        }
        String tagName = QuickFixes.resolvedTagName(diagnostic, tagNode);
        TagType type = language.tagType(tagName).orElse(null);
        if (type == null) {
            return List.of();
        }
        TagAttribute attribute = TagCompletions.findAttribute(type, attrName).orElse(null);
        if (attribute == null) {
            return List.of();
        }
        String placeholder = placeholderValue(attribute.type(), 0);
        SyntaxNode arguments = tagNode.node(NodeKind.ARGUMENTS);
        String text = tree.text();

        if (arguments == null) {
            List<TextEdit> edits = new ArrayList<>(2);
            SyntaxNode feature = QuickFixes.findEnclosing(tree, tagNode.offset(), NodeKind.FEATURE);
            if (feature != null && !tree.extended(feature)) {
                edits.add(QuickFixes.promoteExtendedEdit(tree, feature));
            }
            edits.add(TextEdit.insert(tagNode.end(), "(" + attribute.name() + " = " + placeholder + ")"));
            return List.of(new Fix(Kind.ADD_MISSING_ATTRIBUTE,
                    Diagnostic.argumentMap("tag", tagName, "attribute", attribute.name()), diagnostic, edits, true));
        }

        SyntaxToken lparen = arguments.token(TokenKind.LPAREN);
        SyntaxToken rparen = arguments.token(TokenKind.RPAREN);
        if (lparen == null || rparen == null) {
            return List.of();
        }

        List<SyntaxNode> attrs = arguments.nodes(NodeKind.ATTRIBUTE);
        TextEdit edit;
        if (!attrs.isEmpty()) {
            SyntaxNode lastAttr = attrs.get(attrs.size() - 1);
            int lparenLine = tree.line(lparen.offset());
            int rparenLine = tree.line(rparen.offset());
            int lastAttrLine = tree.line(lastAttr.offset());
            int lastAttrLineStart = tree.lineStart(lastAttrLine);
            int lastAttrEndLine = tree.line(Math.max(lastAttr.offset(), lastAttr.end() - 1));
            if (lparenLine != rparenLine && lastAttrLine > lparenLine
                    && QuickFixes.onlyHorizontalSpace(text, lastAttrLineStart, lastAttr.offset())) {
                String indent = text.substring(lastAttrLineStart, lastAttr.offset());
                String added = QuickFixes.detectEol(text) + indent + attribute.name() + " = " + placeholder;
                if (rparenLine == lastAttrEndLine) {
                    edit = TextEdit.insert(lastAttr.end(), "," + added);
                } else {
                    // below the last attribute's line, so its comment stays with it; its trailing comma, if any, too
                    int lineEnd = QuickFixes.lineEndOffset(text, tree.lineStart(lastAttrEndLine));
                    SyntaxToken trailingComma = findCommaBetween(arguments, lastAttr.end(), lineEnd);
                    List<TextEdit> edits = trailingComma != null ? List.of(TextEdit.insert(lineEnd, added + ","))
                            : lineEnd == lastAttr.end() ? List.of(TextEdit.insert(lineEnd, "," + added))
                            : List.of(TextEdit.insert(lastAttr.end(), ","), TextEdit.insert(lineEnd, added));
                    return List.of(new Fix(Kind.ADD_MISSING_ATTRIBUTE,
                            Diagnostic.argumentMap("tag", tagName, "attribute", attribute.name()), diagnostic, edits,
                            true));
                }
            } else {
                edit = TextEdit.insert(lastAttr.end(), ", " + attribute.name() + " = " + placeholder);
            }
        } else {
            SyntaxElement posValue = QuickFixes.positionalValue(arguments);
            if (posValue == null) {
                int rparenLineStart = tree.lineStart(tree.line(rparen.offset()));
                if (hasCommentBetween(arguments, lparen.end(), rparen.offset())
                        && QuickFixes.onlyHorizontalSpace(text, rparenLineStart, rparen.offset())) {
                    // a line of its own above the ')', one level in from it
                    String indent = text.substring(rparenLineStart, rparen.offset());
                    edit = TextEdit.insert(rparenLineStart, indent + (indent.contains("\t") ? "\t" : "  ")
                            + attribute.name() + " = " + placeholder + QuickFixes.detectEol(text));
                } else if (hasCommentBetween(arguments, lparen.end(), rparen.offset())) {
                    edit = TextEdit.insert(rparen.offset(), attribute.name() + " = " + placeholder);
                } else {
                    edit = TextEdit.replace(/* offset= */ lparen.end(), /* end= */ rparen.offset(),
                            attribute.name() + " = " + placeholder);
                }
            } else {
                SyntaxToken trailingComma = arguments.token(TokenKind.COMMA);
                int replaceEnd = trailingComma != null && trailingComma.offset() >= posValue.end()
                        ? trailingComma.end() : posValue.end();
                String posText = text.substring(posValue.offset(), posValue.end());
                edit = TextEdit.replace(posValue.offset(), replaceEnd,
                        "value = " + posText + ", " + attribute.name() + " = " + placeholder);
            }
        }
        return List.of(new Fix(Kind.ADD_MISSING_ATTRIBUTE,
                Diagnostic.argumentMap("tag", tagName, "attribute", attribute.name()), diagnostic, List.of(edit),
                true));
    }

    private static String placeholderValue(AttributeType type, int depth) {
        if (type.array()) {
            return "[]";
        }
        return switch (type.kind()) {
            case STRING -> "\"\"";
            case CHAR -> "\"a\"";
            case BOOLEAN -> "false";
            case BYTE, SHORT, INT, LONG -> "0";
            case FLOAT, DOUBLE -> "0.0";
            case ENUM -> !type.constants().isEmpty() ? type.constants().get(0) : "\"\"";
            case CLASS -> "\"java.lang.Object\"";
            case TAG -> nestedPlaceholder(type.nested(), depth);
        };
    }

    private static String nestedPlaceholder(@Nullable TagType nested, int depth) {
        if (nested == null || depth >= MAX_PLACEHOLDER_DEPTH) {
            return "{}";
        }
        List<String> requiredAssignments = requiredAssignments(nested, depth);
        if (requiredAssignments.isEmpty()) {
            return "{}";
        }
        return "{ " + String.join(", ", requiredAssignments) + " }";
    }

    /**
     * @param type a tag type
     * @return the tag as written with a placeholder for each required attribute, such as {@code @Owner(team = "")},
     *         or {@code @Owner} when it requires none
     */
    static String requiredTagText(TagType type) {
        List<String> requiredAssignments = requiredAssignments(type, 0);
        return "@" + type.name()
                + (requiredAssignments.isEmpty() ? "" : "(" + String.join(", ", requiredAssignments) + ")");
    }

    /** {@code name = placeholder} for each required attribute of {@code type}, an alias counting once. */
    private static List<String> requiredAssignments(TagType type, int depth) {
        Set<String> covered = new HashSet<>();
        List<String> requiredAssignments = new ArrayList<>();
        for (TagAttribute attr : type.attributes()) {
            if (covered.contains(attr.name())) {
                continue;
            }
            if (attr.required() && attr.aliases().stream().noneMatch(covered::contains)) {
                requiredAssignments.add(attr.name() + " = " + placeholderValue(attr.type(), depth + 1));
                covered.add(attr.name());
                covered.addAll(attr.aliases());
            }
        }
        return requiredAssignments;
    }

    // ------------------------------------------------------------------------------------------------
    // RENAME_ATTRIBUTE / REMOVE_ATTRIBUTE
    // ------------------------------------------------------------------------------------------------

    static List<Fix> fixUnknownAttribute(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode tagNode = QuickFixes.findTagNode(tree, diagnostic);
        String unknownAttr = diagnostic.arguments().get("attribute");
        if (tagNode == null || unknownAttr == null || unknownAttr.isEmpty()) {
            return List.of();
        }
        String tagName = QuickFixes.resolvedTagName(diagnostic, tagNode);
        TagType type = language.tagType(tagName).orElse(null);
        SyntaxNode arguments = tagNode.node(NodeKind.ARGUMENTS);
        if (type == null || arguments == null) {
            return List.of();
        }
        SyntaxToken tagToken = tagNode.token(TokenKind.TAG);
        List<SyntaxNode> attrs = arguments.nodes(NodeKind.ATTRIBUTE);

        if (!attrs.isEmpty()) {
            int attrIndex = findAttributeIndex(attrs, unknownAttr);
            if (attrIndex < 0) {
                return List.of();
            }
            SyntaxNode attrNode = attrs.get(attrIndex);
            SyntaxToken keyToken = attrNode.token(TokenKind.WORD);
            if (keyToken == null) {
                return List.of();
            }
            Set<String> satisfied = satisfiedAttributes(type, attrs, attrNode);
            List<NameSimilarity.CandidateMatch> rawMatches = new ArrayList<>();
            for (TagAttribute candidate : type.attributes()) {
                if (!satisfied.contains(candidate.name())) {
                    NameSimilarity.addCandidateMatch(rawMatches, unknownAttr, candidate.name(), false);
                }
            }
            List<NameSimilarity.CandidateMatch> top = NameSimilarity.topMatches(rawMatches, unknownAttr, true);
            List<Fix> fixes = new ArrayList<>(top.size() + 1);
            for (int i = 0; i < top.size(); i++) {
                NameSimilarity.CandidateMatch match = top.get(i);
                boolean preferred = i == 0 && NameSimilarity.isUnambiguousBest(match, top);
                TextEdit renameEdit = TextEdit.replace(keyToken.offset(), keyToken.end(), match.candidate());
                fixes.add(new Fix(Kind.RENAME_ATTRIBUTE,
                        Diagnostic.argumentMap("tag", tagName, "from", unknownAttr, "to", match.candidate()),
                        diagnostic, List.of(renameEdit), preferred));
            }
            List<TextEdit> removeEdits = removeAttributeEdits(tree, tagToken, arguments, attrs, attrIndex);
            fixes.add(new Fix(Kind.REMOVE_ATTRIBUTE,
                    Diagnostic.argumentMap("tag", tagName, "attribute", unknownAttr), diagnostic, removeEdits,
                    false));
            return List.copyOf(fixes);
        }

        if ("value".equals(unknownAttr)) {
            SyntaxElement posValue = QuickFixes.positionalValue(arguments);
            if (posValue == null) {
                return List.of();
            }
            List<Fix> fixes = new ArrayList<>(2);
            List<TagAttribute> required = new ArrayList<>();
            for (TagAttribute attr : type.attributes()) {
                if (attr.required()) {
                    required.add(attr);
                }
            }
            if (required.size() == 1) {
                String targetName = required.get(0).name();
                fixes.add(new Fix(Kind.RENAME_ATTRIBUTE,
                        Diagnostic.argumentMap("tag", tagName, "from", "value", "to", targetName),
                        diagnostic, List.of(TextEdit.insert(posValue.offset(), targetName + " = ")), false));
            }
            int removeFrom = tagToken != null ? tagToken.end() : arguments.offset();
            fixes.add(new Fix(Kind.REMOVE_ATTRIBUTE,
                    Diagnostic.argumentMap("tag", tagName, "attribute", "value"), diagnostic,
                    List.of(TextEdit.delete(removeFrom, arguments.end())), false));
            return List.copyOf(fixes);
        }
        return List.of();
    }

    private static int findAttributeIndex(List<SyntaxNode> attrs, String attributeName) {
        for (int i = 0; i < attrs.size(); i++) {
            SyntaxToken key = attrs.get(i).token(TokenKind.WORD);
            if (key != null && key.text().equals(attributeName)) {
                return i;
            }
        }
        return -1;
    }

    private static Set<String> satisfiedAttributes(TagType type, List<SyntaxNode> attrs, SyntaxNode excluded) {
        Set<String> satisfied = new HashSet<>();
        for (SyntaxNode attr : attrs) {
            if (attr != excluded) {
                SyntaxToken key = attr.token(TokenKind.WORD);
                if (key != null) {
                    satisfied.add(key.text());
                }
            }
        }
        for (TagAttribute declared : type.attributes()) {
            if (satisfied.contains(declared.name()) || declared.aliases().stream().anyMatch(satisfied::contains)) {
                satisfied.add(declared.name());
                satisfied.addAll(declared.aliases());
            }
        }
        return satisfied;
    }

    private static List<TextEdit> removeAttributeEdits(SyntaxTree tree, @Nullable SyntaxToken tagToken,
                                                       SyntaxNode arguments, List<SyntaxNode> attrs, int index) {
        if (hasCommentBetween(arguments, arguments.offset(), arguments.end())) {
            List<TextEdit> edits = removeCommentedAttributeEdits(tree, tagToken, arguments, attrs, index);
            if (edits != null) {
                return edits;
            }
        }
        if (attrs.size() == 1) {
            int from = tagToken != null ? tagToken.end() : arguments.offset();
            return List.of(TextEdit.delete(from, arguments.end()));
        }
        SyntaxNode attrNode = attrs.get(index);
        if (index < attrs.size() - 1) {
            SyntaxNode nextAttr = attrs.get(index + 1);
            if (!hasCommentBetween(arguments, attrNode.end(), nextAttr.offset())) {
                return List.of(TextEdit.delete(attrNode.offset(), nextAttr.offset()));
            }
            SyntaxToken comma = findCommaBetween(arguments, attrNode.end(), nextAttr.offset());
            if (comma != null) {
                int end = QuickFixes.skipHorizontalSpace(tree.text(), comma.end(), nextAttr.offset());
                return List.of(TextEdit.delete(attrNode.offset(), end));
            }
            return List.of(QuickFixes.removeSpanCleanly(tree, attrNode.offset(), attrNode.end()));
        }
        SyntaxNode prevAttr = attrs.get(index - 1);
        if (!hasCommentBetween(arguments, prevAttr.end(), attrNode.offset())) {
            return List.of(TextEdit.delete(prevAttr.end(), attrNode.end()));
        }
        SyntaxToken comma = findCommaBetween(arguments, prevAttr.end(), attrNode.offset());
        TextEdit cleanAttr = QuickFixes.removeSpanCleanly(tree, attrNode.offset(), attrNode.end());
        if (comma != null && comma.end() <= cleanAttr.offset()) {
            return List.of(TextEdit.delete(comma.offset(), comma.end()), cleanAttr);
        }
        return List.of(cleanAttr);
    }

    /**
     * The lines an attribute fills on its own: from their start to past their break, holding nothing but the attribute,
     * a comma before or after it, and a comment after it, its own.
     *
     * @param start       where the lines start
     * @param end         past their last line break
     * @param commaBefore whether a comma before the attribute is on them
     * @param commaAfter  whether a comma after the attribute is on them
     */
    private record OwnLines(int start, int end, boolean commaBefore, boolean commaAfter) {
    }

    private static @Nullable OwnLines ownLines(SyntaxTree tree, SyntaxNode attr) {
        String text = tree.text();
        int start = tree.lineStart(tree.line(attr.offset()));
        int at = QuickFixes.skipHorizontalSpace(text, start, attr.offset());
        boolean commaBefore = at < attr.offset() && text.charAt(at) == ',';
        if (commaBefore) {
            at = QuickFixes.skipHorizontalSpace(text, at + 1, attr.offset());
        }
        if (at != attr.offset()) {
            return null;
        }
        int lineEnd = QuickFixes.lineEndOffset(text, attr.end());
        at = QuickFixes.skipHorizontalSpace(text, attr.end(), lineEnd);
        boolean commaAfter = at < lineEnd && text.charAt(at) == ',';
        if (commaAfter) {
            at = QuickFixes.skipHorizontalSpace(text, at + 1, lineEnd);
        }
        if (at < lineEnd) {
            SyntaxToken comment = tree.tokenAt(at);
            if (comment == null || comment.kind() != TokenKind.COMMENT || comment.offset() != at) {
                return null;
            }
            at = QuickFixes.skipHorizontalSpace(text, comment.end(), lineEnd);
        }
        return at == lineEnd ? new OwnLines(start, QuickFixes.afterLineBreak(text, lineEnd), commaBefore, commaAfter) : null;
    }

    /**
     * Removes an attribute that fills lines of its own, with its own comment, keeping every other comment; {@code null}
     * when it shares a line, for the edits that work within one.
     */
    private static @Nullable List<TextEdit> removeCommentedAttributeEdits(SyntaxTree tree, @Nullable SyntaxToken tagToken,
                                                                          SyntaxNode arguments, List<SyntaxNode> attrs,
                                                                          int index) {
        SyntaxNode attr = attrs.get(index);
        OwnLines own = ownLines(tree, attr);
        if (own == null) {
            return null;
        }
        TextEdit lines = TextEdit.delete(own.start(), own.end());
        SyntaxNode prev = index > 0 ? attrs.get(index - 1) : null;
        SyntaxNode next = index < attrs.size() - 1 ? attrs.get(index + 1) : null;
        if (next == null) {
            if (prev == null) {
                boolean otherComment = arguments.tokens().stream().anyMatch(token -> token.kind() == TokenKind.COMMENT
                        && (token.offset() < own.start() || token.offset() >= own.end()));
                if (otherComment) {
                    return List.of(lines);
                }
                int from = tagToken != null ? tagToken.end() : arguments.offset();
                return List.of(TextEdit.delete(from, arguments.end()));
            }
            // the last: the comma before it goes too, unless it ended in a comma of its own, as a list may
            SyntaxToken before = own.commaBefore() || own.commaAfter() ? null
                    : findCommaBetween(arguments, prev.end(), own.start());
            return before == null ? List.of(lines) : List.of(TextEdit.delete(before.offset(), before.end()), lines);
        }
        String text = tree.text();
        if (prev != null) {
            if (own.commaBefore() && own.commaAfter()) {
                return List.of(TextEdit.insert(prev.end(), ","), lines);
            }
            if (own.commaBefore() || own.commaAfter()) {
                return List.of(lines);
            }
            SyntaxToken after = findCommaBetween(arguments, own.end(), next.offset());
            if (after != null) {
                return List.of(lines, TextEdit.delete(after.offset(),
                        QuickFixes.skipHorizontalSpace(text, after.end(), next.offset())));
            }
            SyntaxToken before = findCommaBetween(arguments, prev.end(), own.start());
            return before == null ? List.of(lines) : List.of(TextEdit.delete(before.offset(), before.end()), lines);
        }
        // the first: the comma after it goes too
        SyntaxToken after = own.commaAfter() ? null : findCommaBetween(arguments, own.end(), next.offset());
        if (after == null) {
            return List.of(lines);
        }
        return List.of(lines, TextEdit.delete(after.offset(),
                QuickFixes.skipHorizontalSpace(text, after.end(), next.offset())));
    }

    private static @Nullable SyntaxToken findCommaBetween(SyntaxNode parent, int from, int to) {
        for (SyntaxElement child : parent.rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.COMMA
                    && token.offset() >= from && token.end() <= to) {
                return token;
            }
        }
        return null;
    }

    private static boolean hasCommentBetween(SyntaxNode parent, int from, int to) {
        for (SyntaxElement child : parent.rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.COMMENT
                    && token.offset() >= from && token.end() <= to) {
                return true;
            }
        }
        return false;
    }
}
