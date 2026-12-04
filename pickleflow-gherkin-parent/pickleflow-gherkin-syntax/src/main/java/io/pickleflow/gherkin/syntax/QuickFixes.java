package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Portable, data-driven quick fixes for {@linkplain Diagnostic diagnostics} in Extended Gherkin: adding the
 * {@code # extended: true} header, separating adjacent tags, removing repeated or misplaced tags, inserting missing
 * required tag attributes, renaming or removing unknown tags and attributes, and adding missing Scenario Outline
 * {@code Examples} columns.
 *
 * <p>Each fix carries a stable {@link Kind}, named {@code arguments} and surgical {@link TextEdit}s matching the host
 * file's line separator, with {@link Fix#title()} wording it in English (so an editor or language server can act on,
 * filter, or localize fixes by {@link Kind} and {@code arguments} just as it does for {@link Problem}).</p>
 *
 * @since 0.1.0
 */
public final class QuickFixes {

    private static final int MAX_RENAME_SUGGESTIONS = 3;
    private static final int MAX_PLACEHOLDER_DEPTH = 4;

    /** What kind of change a quick fix performs: the stable code editors and language servers act on. */
    public enum Kind {
        /** Inserts or updates {@code # extended: true} before the feature. */
        ADD_EXTENDED_HEADER,
        /** Inserts whitespace between two adjacent tags. */
        SEPARATE_TAGS,
        /** Deletes an offending {@code @Tag}. Arguments: {@code tag}. */
        REMOVE_TAG,
        /** Renames an unknown {@code @Tag} to a known one. Arguments: {@code from}, {@code to}. */
        RENAME_TAG,
        /** Adds a missing required attribute to a {@code @Tag}. Arguments: {@code tag}, {@code attribute}. */
        ADD_MISSING_ATTRIBUTE,
        /** Renames an unknown tag attribute. Arguments: {@code tag}, {@code from}, {@code to}. */
        RENAME_ATTRIBUTE,
        /** Removes an unknown tag attribute. Arguments: {@code tag}, {@code attribute}. */
        REMOVE_ATTRIBUTE,
        /** Appends a missing {@code <column>} to the outline's {@code Examples}. Arguments: {@code column}. */
        ADD_OUTLINE_COLUMN;

        /**
         * Returns an English title for this fix kind and arguments.
         *
         * @param arguments the fix arguments describing what changes
         * @return an English title for this fix kind and arguments
         */
        public String title(Map<String, String> arguments) {
            Map<String, String> a = Objects.requireNonNull(arguments, "arguments");
            return switch (this) {
                case ADD_EXTENDED_HEADER -> "Add '# extended: true' header";
                case SEPARATE_TAGS -> "Insert space between tags";
                case REMOVE_TAG -> "Remove @" + a.get("tag");
                case RENAME_TAG -> "Rename @" + a.get("from") + " to @" + a.get("to");
                case ADD_MISSING_ATTRIBUTE ->
                        "Add attribute '" + a.get("attribute") + "' to @" + a.get("tag");
                case RENAME_ATTRIBUTE ->
                        "Rename attribute '" + a.get("from") + "' to '" + a.get("to") + "'";
                case REMOVE_ATTRIBUTE -> "Remove attribute '" + a.get("attribute") + "'";
                case ADD_OUTLINE_COLUMN -> "Add column '" + a.get("column") + "' to Examples";
            };
        }
    }

    /**
     * One quick fix for a {@link Diagnostic}, as non-overlapping {@link TextEdit}s over the parsed text.
     *
     * @param kind       what kind of fix this is
     * @param arguments  named details of the fix ({@code tag}, {@code from}, {@code to}, {@code attribute},
     *                   {@code column}), in deterministic order
     * @param diagnostic the problem this fix resolves
     * @param edits      non-empty surgical edits against the parsed tree's text
     * @param preferred  whether this fix is an unambiguous auto-fix candidate
     */
    public record Fix(Kind kind, Map<String, String> arguments, Diagnostic diagnostic, List<TextEdit> edits,
                      boolean preferred) {

        /**
         * @throws NullPointerException     if any component is {@code null}
         * @throws IllegalArgumentException if {@code edits} is empty
         */
        public Fix {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(arguments, "arguments");
            Objects.requireNonNull(diagnostic, "diagnostic");
            Objects.requireNonNull(edits, "edits");
            if (arguments.isEmpty()) {
                arguments = Map.of();
            } else {
                Map<String, String> copy = new LinkedHashMap<>(arguments.size());
                arguments.forEach((key, value) -> copy.put(
                        Objects.requireNonNull(key, "argument key"),
                        Objects.requireNonNull(value, "argument value")));
                arguments = Collections.unmodifiableMap(copy);
            }
            edits = List.copyOf(edits);
            if (edits.isEmpty()) {
                throw new IllegalArgumentException("A fix requires at least one edit");
            }
        }

        /**
         * Returns an English title describing this fix.
         *
         * @return an English title describing this fix
         */
        public String title() {
            return kind.title(arguments);
        }
    }

    private QuickFixes() {}

    /**
     * Computes every quick fix available across {@code tree}'s diagnostics, in diagnostic order.
     *
     * @param language configured language rules and tag schemas
     * @param tree     a syntax tree parsed by {@code language}
     * @return quick fixes across the tree
     */
    public static List<Fix> of(GherkinLanguage language, SyntaxTree tree) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(tree, "tree");
        List<Diagnostic> diagnostics = language.diagnostics(tree);
        if (diagnostics.isEmpty()) {
            return List.of();
        }
        List<Fix> fixes = new ArrayList<>();
        for (Diagnostic diagnostic : diagnostics) {
            fixes.addAll(forDiagnostic(language, tree, diagnostic));
        }
        return fixes.isEmpty() ? List.of() : List.copyOf(fixes);
    }

    /**
     * Computes the quick fixes for a single {@link Diagnostic} of {@code tree}.
     *
     * @param language   configured language rules and tag schemas
     * @param tree       a syntax tree parsed by {@code language}
     * @param diagnostic the target diagnostic
     * @return quick fixes for {@code diagnostic}, empty if none applies
     */
    public static List<Fix> forDiagnostic(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(diagnostic, "diagnostic");
        int textLength = tree.text().length();
        if (diagnostic.offset() < 0 || diagnostic.end() > textLength) {
            return List.of();
        }
        return switch (diagnostic.problem()) {
            case EXTENDED_SYNTAX_WITHOUT_HEADER -> addExtendedHeader(tree, diagnostic);
            case TAGS_NOT_SEPARATED -> separateTags(tree, diagnostic);
            case META_TAG_REPEATED, META_TAG_NOT_ALLOWED_HERE -> removeTag(tree, diagnostic);
            case META_TAG_ATTRIBUTE_MISSING -> addMissingAttribute(language, tree, diagnostic);
            case META_TAG_UNKNOWN_ATTRIBUTE -> fixUnknownAttribute(language, tree, diagnostic);
            case META_TAG_UNKNOWN -> fixUnknownTag(language, tree, diagnostic);
            case OUTLINE_UNKNOWN_PARAMETER -> addOutlineColumn(tree, diagnostic);
            default -> List.of();
        };
    }

    // ------------------------------------------------------------------------------------------------
    // EXTENDED_SYNTAX_WITHOUT_HEADER / TAGS_NOT_SEPARATED
    // ------------------------------------------------------------------------------------------------

    private static List<Fix> addExtendedHeader(SyntaxTree tree, Diagnostic diagnostic) {
        String text = tree.text();
        if (text.isEmpty() || diagnostic.offset() >= text.length()) {
            return List.of();
        }
        SyntaxNode feature = findEnclosing(tree, diagnostic.offset(), NodeKind.FEATURE);
        if (feature == null || tree.extended(feature)) {
            return List.of();
        }
        TextEdit edit = promoteExtendedEdit(tree, feature);
        return List.of(new Fix(Kind.ADD_EXTENDED_HEADER, Map.of(), diagnostic, List.of(edit), true));
    }

    private static List<Fix> separateTags(SyntaxTree tree, Diagnostic diagnostic) {
        String text = tree.text();
        int at = diagnostic.offset();
        if (at <= 0 || at >= text.length() || Character.isWhitespace(text.charAt(at - 1))) {
            return List.of();
        }
        return List.of(new Fix(Kind.SEPARATE_TAGS, Map.of(), diagnostic,
                List.of(TextEdit.insert(at, " ")), true));
    }

    private static TextEdit promoteExtendedEdit(SyntaxTree tree, SyntaxNode feature) {
        String text = tree.text();
        List<SyntaxNode> features = tree.root().nodes(NodeKind.FEATURE);
        int featureIndex = features.indexOf(feature);
        int searchFrom = featureIndex > 0 ? features.get(featureIndex - 1).end() : 0;
        SyntaxToken lastExtended = findLastExtendedDirective(tree, searchFrom, feature.offset());
        if (lastExtended != null) {
            return TextEdit.replace(lastExtended.offset(), lastExtended.end(), "# extended: true");
        }
        int insertAt = tree.lineStart(tree.line(feature.offset()));
        return TextEdit.insert(insertAt, "# extended: true" + detectEol(text));
    }

    private static @Nullable SyntaxToken findLastExtendedDirective(SyntaxTree tree, int from, int to) {
        String text = tree.text();
        SyntaxToken found = null;
        for (SyntaxElement child : tree.root().rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.DIRECTIVE
                    && token.offset() >= from && token.end() <= to
                    && Directives.extended(text, token.offset(), token.end()) != null) {
                found = token;
            }
        }
        return found;
    }

    // ------------------------------------------------------------------------------------------------
    // REMOVE_TAG / RENAME_TAG
    // ------------------------------------------------------------------------------------------------

    private static List<Fix> removeTag(SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode tagNode = findTagNode(tree, diagnostic);
        if (tagNode == null) {
            return List.of();
        }
        String tagName = resolvedTagName(diagnostic, tagNode);
        return List.of(new Fix(Kind.REMOVE_TAG, Diagnostic.argumentMap("tag", tagName), diagnostic,
                List.of(removeTagEdit(tree, tagNode)), false));
    }

    private static List<Fix> fixUnknownTag(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode tagNode = findTagNode(tree, diagnostic);
        if (tagNode == null) {
            return List.of();
        }
        SyntaxToken nameToken = tagNode.token(TokenKind.TAG);
        if (nameToken == null || nameToken.length() <= 1) {
            return List.of();
        }
        String unknownName = resolvedTagName(diagnostic, tagNode);
        MetaTarget target = Completions.targetForTag(tree, tagNode);
        Set<String> existingNonRepeatable = Completions.existingTagNamesOnTarget(language, tree, tagNode);

        List<CandidateMatch> rawMatches = new ArrayList<>();
        for (TagType type : language.tagTypes()) {
            if (target != null && !type.targets().contains(target)) {
                continue;
            }
            if (!type.repeatable() && existingNonRepeatable.contains(type.name().toLowerCase(Locale.ROOT))) {
                continue;
            }
            addCandidateMatch(rawMatches, unknownName, type.name(), false);
            for (String alias : type.aliases()) {
                addCandidateMatch(rawMatches, unknownName, alias, true);
            }
        }

        List<CandidateMatch> top = topMatches(rawMatches, unknownName, false);
        List<Fix> fixes = new ArrayList<>(top.size() + 1);
        for (int i = 0; i < top.size(); i++) {
            CandidateMatch match = top.get(i);
            boolean preferred = i == 0 && isUnambiguousBest(match, top);
            TextEdit renameEdit = TextEdit.replace(nameToken.offset(), nameToken.end(), "@" + match.candidate());
            fixes.add(new Fix(Kind.RENAME_TAG, Diagnostic.argumentMap("from", unknownName, "to", match.candidate()),
                    diagnostic, List.of(renameEdit), preferred));
        }
        fixes.add(new Fix(Kind.REMOVE_TAG, Diagnostic.argumentMap("tag", unknownName), diagnostic,
                List.of(removeTagEdit(tree, tagNode)), false));
        return List.copyOf(fixes);
    }

    private static TextEdit removeTagEdit(SyntaxTree tree, SyntaxNode tagNode) {
        return removeSpanCleanly(tree, tagNode.offset(), tagNode.end());
    }

    // ------------------------------------------------------------------------------------------------
    // ADD_MISSING_ATTRIBUTE
    // ------------------------------------------------------------------------------------------------

    private static List<Fix> addMissingAttribute(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode tagNode = findTagNode(tree, diagnostic);
        String attrName = diagnostic.arguments().get("attribute");
        if (tagNode == null || attrName == null || attrName.isEmpty()) {
            return List.of();
        }
        String tagName = resolvedTagName(diagnostic, tagNode);
        TagType type = language.tagType(tagName).orElse(null);
        if (type == null) {
            return List.of();
        }
        TagAttribute attribute = Completions.findAttribute(type, attrName).orElse(null);
        if (attribute == null) {
            return List.of();
        }
        String placeholder = placeholderValue(attribute.type(), 0);
        SyntaxNode arguments = tagNode.node(NodeKind.ARGUMENTS);
        String text = tree.text();

        if (arguments == null) {
            List<TextEdit> edits = new ArrayList<>(2);
            SyntaxNode feature = findEnclosing(tree, tagNode.offset(), NodeKind.FEATURE);
            if (feature != null && !tree.extended(feature)) {
                edits.add(promoteExtendedEdit(tree, feature));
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
                    && onlyHorizontalSpace(text, lastAttrLineStart, lastAttr.offset())) {
                String indent = text.substring(lastAttrLineStart, lastAttr.offset());
                String added = detectEol(text) + indent + attribute.name() + " = " + placeholder;
                if (rparenLine == lastAttrEndLine) {
                    edit = TextEdit.insert(lastAttr.end(), "," + added);
                } else {
                    // below the last attribute's line, so its comment stays with it; its trailing comma, if any, too
                    int lineEnd = lineEndOffset(text, tree.lineStart(lastAttrEndLine));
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
            SyntaxElement posValue = positionalValue(arguments);
            if (posValue == null) {
                int rparenLineStart = tree.lineStart(tree.line(rparen.offset()));
                if (hasCommentBetween(arguments, lparen.end(), rparen.offset())
                        && onlyHorizontalSpace(text, rparenLineStart, rparen.offset())) {
                    // a line of its own above the ')', one level in from it
                    String indent = text.substring(rparenLineStart, rparen.offset());
                    edit = TextEdit.insert(rparenLineStart, indent + (indent.contains("\t") ? "\t" : "  ")
                            + attribute.name() + " = " + placeholder + detectEol(text));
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
        Set<String> covered = new HashSet<>();
        List<String> requiredAssignments = new ArrayList<>();
        for (TagAttribute attr : nested.attributes()) {
            if (covered.contains(attr.name())) {
                continue;
            }
            if (attr.required() && attr.aliases().stream().noneMatch(covered::contains)) {
                requiredAssignments.add(attr.name() + " = " + placeholderValue(attr.type(), depth + 1));
                covered.add(attr.name());
                covered.addAll(attr.aliases());
            }
        }
        if (requiredAssignments.isEmpty()) {
            return "{}";
        }
        return "{ " + String.join(", ", requiredAssignments) + " }";
    }

    // ------------------------------------------------------------------------------------------------
    // RENAME_ATTRIBUTE / REMOVE_ATTRIBUTE
    // ------------------------------------------------------------------------------------------------

    private static List<Fix> fixUnknownAttribute(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode tagNode = findTagNode(tree, diagnostic);
        String unknownAttr = diagnostic.arguments().get("attribute");
        if (tagNode == null || unknownAttr == null || unknownAttr.isEmpty()) {
            return List.of();
        }
        String tagName = resolvedTagName(diagnostic, tagNode);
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
            List<CandidateMatch> rawMatches = new ArrayList<>();
            for (TagAttribute candidate : type.attributes()) {
                if (!satisfied.contains(candidate.name())) {
                    addCandidateMatch(rawMatches, unknownAttr, candidate.name(), false);
                }
            }
            List<CandidateMatch> top = topMatches(rawMatches, unknownAttr, true);
            List<Fix> fixes = new ArrayList<>(top.size() + 1);
            for (int i = 0; i < top.size(); i++) {
                CandidateMatch match = top.get(i);
                boolean preferred = i == 0 && isUnambiguousBest(match, top);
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
            SyntaxElement posValue = positionalValue(arguments);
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
                int end = skipHorizontalSpace(tree.text(), comma.end(), nextAttr.offset());
                return List.of(TextEdit.delete(attrNode.offset(), end));
            }
            return List.of(removeSpanCleanly(tree, attrNode.offset(), attrNode.end()));
        }
        SyntaxNode prevAttr = attrs.get(index - 1);
        if (!hasCommentBetween(arguments, prevAttr.end(), attrNode.offset())) {
            return List.of(TextEdit.delete(prevAttr.end(), attrNode.end()));
        }
        SyntaxToken comma = findCommaBetween(arguments, prevAttr.end(), attrNode.offset());
        TextEdit cleanAttr = removeSpanCleanly(tree, attrNode.offset(), attrNode.end());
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
        int at = skipHorizontalSpace(text, start, attr.offset());
        boolean commaBefore = at < attr.offset() && text.charAt(at) == ',';
        if (commaBefore) {
            at = skipHorizontalSpace(text, at + 1, attr.offset());
        }
        if (at != attr.offset()) {
            return null;
        }
        int lineEnd = lineEndOffset(text, attr.end());
        at = skipHorizontalSpace(text, attr.end(), lineEnd);
        boolean commaAfter = at < lineEnd && text.charAt(at) == ',';
        if (commaAfter) {
            at = skipHorizontalSpace(text, at + 1, lineEnd);
        }
        if (at < lineEnd) {
            SyntaxToken comment = tree.tokenAt(at);
            if (comment == null || comment.kind() != TokenKind.COMMENT || comment.offset() != at) {
                return null;
            }
            at = skipHorizontalSpace(text, comment.end(), lineEnd);
        }
        return at == lineEnd ? new OwnLines(start, afterLineBreak(text, lineEnd), commaBefore, commaAfter) : null;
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
        if (prev == null && next == null) {
            boolean otherComment = arguments.tokens().stream().anyMatch(token -> token.kind() == TokenKind.COMMENT
                    && (token.offset() < own.start() || token.offset() >= own.end()));
            if (otherComment) {
                return List.of(lines);
            }
            int from = tagToken != null ? tagToken.end() : arguments.offset();
            return List.of(TextEdit.delete(from, arguments.end()));
        }
        String text = tree.text();
        if (prev != null && next != null) {
            if (own.commaBefore() && own.commaAfter()) {
                return List.of(TextEdit.insert(prev.end(), ","), lines);
            }
            if (own.commaBefore() || own.commaAfter()) {
                return List.of(lines);
            }
            SyntaxToken after = findCommaBetween(arguments, own.end(), next.offset());
            if (after != null) {
                return List.of(lines, TextEdit.delete(after.offset(),
                        skipHorizontalSpace(text, after.end(), next.offset())));
            }
            SyntaxToken before = findCommaBetween(arguments, prev.end(), own.start());
            return before == null ? List.of(lines) : List.of(TextEdit.delete(before.offset(), before.end()), lines);
        }
        if (prev != null) {
            // the last: the comma before it goes too, unless it ended in a comma of its own, as a list may
            SyntaxToken before = own.commaBefore() || own.commaAfter() ? null
                    : findCommaBetween(arguments, prev.end(), own.start());
            return before == null ? List.of(lines) : List.of(TextEdit.delete(before.offset(), before.end()), lines);
        }
        // the first: the comma after it goes too
        SyntaxToken after = own.commaAfter() || next == null ? null : findCommaBetween(arguments, own.end(), next.offset());
        return after == null || next == null ? List.of(lines)
                : List.of(lines, TextEdit.delete(after.offset(), skipHorizontalSpace(text, after.end(), next.offset())));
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

    // ------------------------------------------------------------------------------------------------
    // ADD_OUTLINE_COLUMN
    // ------------------------------------------------------------------------------------------------

    private static List<Fix> addOutlineColumn(SyntaxTree tree, Diagnostic diagnostic) {
        String columnName = diagnostic.arguments().get("name");
        if (columnName == null || columnName.isBlank()) {
            return List.of();
        }
        SyntaxNode outline = ScenarioOutlines.at(tree, diagnostic.offset()).orElse(null);
        if (outline == null) {
            return List.of();
        }
        String escaped = escapeCell(columnName);
        String headerAddition = " " + escaped + " |";
        String rowAddition = " " + " ".repeat(escaped.length()) + " |";

        List<SyntaxNode> examplesList = outline.nodes(NodeKind.EXAMPLES);
        if (examplesList.isEmpty()) {
            return List.of();
        }
        List<TextEdit> edits = new ArrayList<>();
        SyntaxNode firstWithoutTable = null;
        for (SyntaxNode examples : examplesList) {
            SyntaxNode table = examples.node(NodeKind.DATA_TABLE);
            if (table == null) {
                if (firstWithoutTable == null) {
                    firstWithoutTable = examples;
                }
                continue;
            }
            List<SyntaxNode> rows = table.nodes(NodeKind.ROW);
            if (rows.isEmpty()) {
                continue;
            }
            SyntaxNode headerRow = rows.get(0);
            SyntaxToken headerPipe = lastClosedPipe(headerRow);
            if (headerPipe == null || TableCells.of(tree, headerRow).contains(columnName)) {
                continue;
            }
            edits.add(TextEdit.insert(headerPipe.end(), headerAddition));
            for (int i = 1; i < rows.size(); i++) {
                SyntaxToken rowPipe = lastClosedPipe(rows.get(i));
                if (rowPipe != null) {
                    edits.add(TextEdit.insert(rowPipe.end(), rowAddition));
                }
            }
        }

        if (edits.isEmpty() && firstWithoutTable != null) {
            String text = tree.text();
            SyntaxToken kw = firstWithoutTable.token(TokenKind.EXAMPLES_KEYWORD);
            String indent = "";
            if (kw != null) {
                int kwLineStart = tree.lineStart(tree.line(kw.offset()));
                if (onlyHorizontalSpace(text, kwLineStart, kw.offset())) {
                    indent = text.substring(kwLineStart, kw.offset());
                }
            }
            SyntaxToken anchorToken = lastSignificantToken(firstWithoutTable);
            if (anchorToken == null) {
                return List.of();
            }
            int anchorLine = tree.line(anchorToken.end() - 1);
            int lineEnd = lineEndOffset(text, tree.lineStart(anchorLine));
            int afterBreak = afterLineBreak(text, lineEnd);
            String eol = detectEol(text);
            String rowLine = indent + "  |" + headerAddition + eol;
            if (afterBreak > lineEnd) {
                edits.add(TextEdit.insert(afterBreak, rowLine));
            } else {
                edits.add(TextEdit.insert(lineEnd, eol + rowLine));
            }
        }

        if (edits.isEmpty()) {
            return List.of();
        }
        return List.of(new Fix(Kind.ADD_OUTLINE_COLUMN, Diagnostic.argumentMap("column", columnName), diagnostic,
                edits, true));
    }

    private static @Nullable SyntaxToken lastClosedPipe(SyntaxNode row) {
        int pipes = 0;
        SyntaxToken lastPipe = null;
        SyntaxToken lastNonTrivia = null;
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token && !token.kind().isTrivia()) {
                lastNonTrivia = token;
                if (token.kind() == TokenKind.PIPE) {
                    pipes++;
                    lastPipe = token;
                }
            }
        }
        return pipes >= 2 && lastPipe != null && Objects.equals(lastNonTrivia, lastPipe) ? lastPipe : null;
    }

    private static String escapeCell(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' || c == '|') {
                out.append('\\').append(c);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------------------------------------
    // Similarity ranking (Optimal String Alignment / Damerau-Levenshtein)
    // ------------------------------------------------------------------------------------------------

    private record CandidateMatch(String candidate, int distance, boolean alias, int caseDiff) {}

    private static void addCandidateMatch(List<CandidateMatch> out, String unknown, String candidate,
                                          boolean alias) {
        if (alias ? candidate.equalsIgnoreCase(unknown) : candidate.equals(unknown)) {
            return;
        }
        String lowerUnknown = unknown.toLowerCase(Locale.ROOT);
        String lowerCandidate = candidate.toLowerCase(Locale.ROOT);
        int maxLen = Math.max(lowerUnknown.length(), lowerCandidate.length());
        int distance = damerauLevenshtein(lowerUnknown, lowerCandidate);
        int limit = maxLen <= 3 ? 1 : (maxLen <= 5 ? 2 : Math.min(3, maxLen / 2));
        if (distance == 0 || (distance < maxLen && distance <= limit)) {
            int caseDiff = candidate.equals(unknown) ? 0 : 1;
            out.add(new CandidateMatch(candidate, distance, alias, caseDiff));
        }
    }

    private static List<CandidateMatch> topMatches(List<CandidateMatch> raw, String unknown, boolean caseSensitive) {
        if (raw.isEmpty()) {
            return List.of();
        }
        List<CandidateMatch> sorted = new ArrayList<>(raw);
        sorted.sort(Comparator.comparingInt(CandidateMatch::distance)
                .thenComparingInt(m -> m.alias() ? 1 : 0)
                .thenComparingInt(CandidateMatch::caseDiff)
                .thenComparing(CandidateMatch::candidate));
        List<CandidateMatch> unique = new ArrayList<>(MAX_RENAME_SUGGESTIONS);
        Set<String> seen = new LinkedHashSet<>();
        for (CandidateMatch match : sorted) {
            if (caseSensitive ? match.candidate().equals(unknown) : match.candidate().equalsIgnoreCase(unknown)) {
                continue;
            }
            String dedupKey = caseSensitive ? match.candidate() : match.candidate().toLowerCase(Locale.ROOT);
            if (seen.add(dedupKey)) {
                unique.add(match);
                if (unique.size() == MAX_RENAME_SUGGESTIONS) {
                    break;
                }
            }
        }
        return unique;
    }

    private static boolean isUnambiguousBest(CandidateMatch best, List<CandidateMatch> ranked) {
        if (best.distance() > 2) {
            return false;
        }
        return ranked.size() == 1 || best.distance() < ranked.get(1).distance();
    }

    private static int damerauLevenshtein(String a, String b) {
        int n = a.length();
        int m = b.length();
        if (n == 0) {
            return m;
        }
        if (m == 0) {
            return n;
        }
        int[] prevPrev = new int[m + 1];
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                char cb = b.charAt(j - 1);
                int cost = ca == cb ? 0 : 1;
                int val = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                if (i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb) {
                    val = Math.min(val, prevPrev[j - 2] + 1);
                }
                curr[j] = val;
            }
            int[] tmp = prevPrev;
            prevPrev = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }

    // ------------------------------------------------------------------------------------------------
    // Tree & text helpers
    // ------------------------------------------------------------------------------------------------

    private static @Nullable SyntaxNode findTagNode(SyntaxTree tree, Diagnostic diagnostic) {
        if (diagnostic.offset() >= tree.text().length()) {
            return null;
        }
        List<SyntaxNode> path = tree.nodesAt(diagnostic.offset());
        for (int i = path.size() - 1; i >= 0; i--) {
            SyntaxNode node = path.get(i);
            if (node.kind() == NodeKind.TAG && node.offset() == diagnostic.offset()
                    && node.end() == diagnostic.end()) {
                return node;
            }
        }
        return null;
    }

    private static @Nullable SyntaxNode findEnclosing(SyntaxTree tree, int offset, NodeKind kind) {
        List<SyntaxNode> path = tree.nodesAt(Math.min(offset, tree.text().length()));
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).kind() == kind) {
                return path.get(i);
            }
        }
        return null;
    }

    private static String resolvedTagName(Diagnostic diagnostic, SyntaxNode tagNode) {
        String fromDiag = diagnostic.arguments().get("tag");
        if (fromDiag != null && !fromDiag.isEmpty()) {
            return fromDiag;
        }
        SyntaxToken token = tagNode.token(TokenKind.TAG);
        if (token != null && token.length() > 1) {
            return token.text().substring(1);
        }
        return "";
    }

    private static @Nullable SyntaxElement positionalValue(SyntaxNode arguments) {
        for (SyntaxElement child : arguments.rawChildren()) {
            if (child instanceof SyntaxNode) {
                return child;
            }
            if (child instanceof SyntaxToken token && !token.kind().isTrivia()
                    && token.kind() != TokenKind.LPAREN && token.kind() != TokenKind.RPAREN
                    && token.kind() != TokenKind.COMMA) {
                return child;
            }
        }
        return null;
    }

    private static @Nullable SyntaxToken lastSignificantToken(SyntaxNode node) {
        SyntaxElement[] children = node.rawChildren();
        for (int i = children.length - 1; i >= 0; i--) {
            SyntaxElement child = children[i];
            if (child instanceof SyntaxToken token && !token.kind().isTrivia()) {
                return token;
            }
            if (child instanceof SyntaxNode inner) {
                SyntaxToken nested = lastSignificantToken(inner);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static TextEdit removeSpanCleanly(SyntaxTree tree, int start, int end) {
        String text = tree.text();
        int startLine = tree.line(start);
        int endLine = tree.line(Math.max(start, end - 1));
        int startLineOffset = tree.lineStart(startLine);
        int endLineEnd = lineEndOffset(text, tree.lineStart(endLine));
        boolean nothingBefore = onlyHorizontalSpace(text, startLineOffset, start);
        boolean nothingAfter = onlyHorizontalSpace(text, end, endLineEnd);
        if (nothingBefore && nothingAfter) {
            return TextEdit.delete(startLineOffset, afterLineBreak(text, endLineEnd));
        }
        if (!nothingBefore) {
            int at = start - 1;
            while (at >= startLineOffset && isHorizontalSpace(text.charAt(at))) {
                at--;
            }
            return TextEdit.delete(at + 1, end);
        }
        int nextNonSpace = skipHorizontalSpace(text, end, endLineEnd);
        return TextEdit.delete(start, nextNonSpace);
    }

    private static boolean onlyHorizontalSpace(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!isHorizontalSpace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static int skipHorizontalSpace(String text, int from, int limit) {
        int at = from;
        while (at < limit && isHorizontalSpace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    private static boolean isHorizontalSpace(char c) {
        return c == ' ' || c == '\t';
    }

    private static int lineEndOffset(String text, int lineStart) {
        int at = lineStart;
        while (at < text.length() && text.charAt(at) != '\n' && text.charAt(at) != '\r') {
            at++;
        }
        return at;
    }

    private static int afterLineBreak(String text, int lineEnd) {
        if (lineEnd >= text.length()) {
            return text.length();
        }
        if (text.charAt(lineEnd) == '\r' && lineEnd + 1 < text.length() && text.charAt(lineEnd + 1) == '\n') {
            return lineEnd + 2;
        }
        return lineEnd + 1;
    }

    private static String detectEol(String text) {
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c == '\r') {
                return i + 1 < len && text.charAt(i + 1) == '\n' ? "\r\n" : "\r";
            }
            if (c == '\n') {
                return "\n";
            }
        }
        return "\n";
    }
}
