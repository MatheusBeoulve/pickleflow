package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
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
 * required tag attributes, adding required tags, renaming or removing unknown tags and attributes, adding missing
 * Scenario Outline {@code Examples} columns, adding the {@code Examples} an outline lacks or making it a plain
 * scenario, fitting a table row to its table's width, and replacing a step value its parameter type rejects with a
 * sample.
 *
 * <p>Each fix carries a stable {@link Kind}, named {@code arguments} and surgical {@link TextEdit}s matching the host
 * file's line separator, with {@link Fix#title()} wording it in English (so an editor or language server can act on,
 * filter, or localize fixes by {@link Kind} and {@code arguments} just as it does for {@link Problem}).</p>
 *
 * @since 0.1.0
 */
public final class QuickFixes {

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
        ADD_OUTLINE_COLUMN,
        /** Adds a required {@code @Tag}, with placeholders for its required attributes, on a line of its own above the
         * innermost element that may carry it: the one missing it, or an enclosing one. Arguments: {@code tag}. */
        ADD_REQUIRED_TAG,
        /** Replaces a step's value that its parameter type rejects with a sample it accepts. Arguments: {@code value},
         * {@code parameterType}, {@code sample}. */
        REPLACE_STEP_VALUE,
        /** Replaces a tag attribute's value its enum does not have with one of its constants, kept quoted when it
         * was. Arguments: {@code tag}, {@code attribute}, {@code from}, {@code to}. */
        REPLACE_ATTRIBUTE_VALUE,
        /** Adds an {@code Examples} table to an outline that has none, a column for each {@code <column>} it names
         * and one row to fill in. Arguments: {@code columns}, its columns joined with {@code ", "}. */
        ADD_EXAMPLES,
        /** Rewrites an outline naming no {@code <column>} and having no {@code Examples} as a plain scenario, with the
         * feature's language's keyword. Arguments: {@code keyword}. */
        CHANGE_TO_SCENARIO,
        /** Adds the cells a table row lacks, empty and as wide as their columns' first cell. Arguments: {@code count}.
         */
        ADD_ROW_CELLS,
        /** Removes the cells of a table row past its table's width. Arguments: {@code count}, and {@code values}, the
         * cells' values quoted and joined with {@code ", "}, empty when every one is blank. */
        REMOVE_ROW_CELLS;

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
                case ADD_REQUIRED_TAG -> "Add @" + a.get("tag");
                case REPLACE_STEP_VALUE ->
                        "Replace '" + a.get("value") + "' with a sample " + a.get("parameterType") + ": " + a.get("sample");
                case REPLACE_ATTRIBUTE_VALUE ->
                        "Replace " + a.get("attribute") + " '" + a.get("from") + "' with " + a.get("to");
                case ADD_EXAMPLES -> "Add Examples with " + a.get("columns");
                case CHANGE_TO_SCENARIO -> "Change to '" + a.get("keyword") + "'";
                case ADD_ROW_CELLS -> "Add " + cells(a.get("count"), "empty cell");
                case REMOVE_ROW_CELLS -> a.getOrDefault("values", "").isEmpty()
                        ? "Remove " + cells(a.get("count"), "empty cell")
                        : "Remove " + ("1".equals(a.get("count")) ? "cell " : "cells ") + a.get("values");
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
            case META_TAG_ATTRIBUTE_MISSING -> AttributeFixes.addMissingAttribute(language, tree, diagnostic);
            case META_TAG_UNKNOWN_ATTRIBUTE -> AttributeFixes.fixUnknownAttribute(language, tree, diagnostic);
            case META_TAG_UNKNOWN -> fixUnknownTag(language, tree, diagnostic);
            case OUTLINE_UNKNOWN_PARAMETER -> addOutlineColumn(tree, diagnostic);
            case META_TAG_MISSING -> addRequiredTag(language, tree, diagnostic);
            case STEP_ARGUMENT_INVALID -> replaceStepValue(tree, diagnostic);
            case META_TAG_ATTRIBUTE_INVALID -> replaceAttributeValue(tree, diagnostic);
            case OUTLINE_WITHOUT_EXAMPLES -> completeOutline(tree, diagnostic);
            case ROW_WIDTH -> fitRow(tree, diagnostic);
            default -> List.of();
        };
    }

    // ------------------------------------------------------------------------------------------------
    // ADD_ROW_CELLS, REMOVE_ROW_CELLS
    // ------------------------------------------------------------------------------------------------

    /**
     * Fits a row to its table's width, the cell count of its first row: a short row gets empty cells as wide as their
     * columns' first cell, after its last; a long one loses the cells past the width, preferred only when every one
     * is blank, as no value is lost then.
     */
    private static List<Fix> fitRow(SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode table = TableEdits.tableAt(tree, diagnostic.offset()).orElse(null);
        if (table == null) {
            return List.of();
        }
        List<SyntaxNode> rows = table.nodes(NodeKind.ROW);
        SyntaxNode row = rows.stream().filter(r -> r.offset() == diagnostic.offset()).findFirst().orElse(null);
        if (row == null || row.equals(rows.getFirst())) {
            return List.of();
        }
        List<SyntaxToken> pipes = pipes(row);
        List<SyntaxToken> headerPipes = pipes(rows.getFirst());
        int width = headerPipes.size() - 1;
        int cells = pipes.size() - 1;
        if (cells < 1 || width < 1 || cells == width) {
            return List.of();
        }
        if (cells < width) {
            StringBuilder added = new StringBuilder();
            for (int column = cells; column < width; column++) {
                // as wide as the column's first cell, its padding included
                int gap = headerPipes.get(column + 1).offset() - headerPipes.get(column).end();
                added.append(" ".repeat(Math.max(gap, 2))).append('|');
            }
            int count = width - cells;
            return List.of(new Fix(Kind.ADD_ROW_CELLS, Diagnostic.argumentMap("count", String.valueOf(count)),
                    diagnostic, List.of(TextEdit.insert(pipes.getLast().end(), added.toString())), true));
        }
        List<String> values = TableCells.of(tree, row).subList(width, cells);
        boolean blank = values.stream().allMatch(String::isBlank);
        Map<String, String> arguments = new LinkedHashMap<>();
        arguments.put("count", String.valueOf(cells - width));
        arguments.put("values", blank ? "" : String.join(", ", values.stream().map(v -> "'" + v + "'").toList()));
        return List.of(new Fix(Kind.REMOVE_ROW_CELLS, arguments, diagnostic,
                List.of(TextEdit.replace(pipes.get(width).end(), pipes.getLast().end(), "")), blank));
    }

    /** The pipes of a row, in order. */
    private static List<SyntaxToken> pipes(SyntaxNode row) {
        List<SyntaxToken> pipes = new ArrayList<>();
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.PIPE) {
                pipes.add(token);
            }
        }
        return pipes;
    }

    /** Such as {@code 1 empty cell} or {@code 2 empty cells}. */
    private static String cells(@Nullable String count, String noun) {
        return count + " " + noun + ("1".equals(count) ? "" : "s");
    }

    // ------------------------------------------------------------------------------------------------
    // ADD_EXAMPLES, CHANGE_TO_SCENARIO
    // ------------------------------------------------------------------------------------------------

    /**
     * An outline without {@code Examples} either gets a table, a column for each {@code <column>} it names, in the
     * order it names them, and a row to fill in; or, naming none, which a table could not have a column for, becomes
     * a plain scenario.
     */
    private static List<Fix> completeOutline(SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode outline = ScenarioOutlines.at(tree, diagnostic.offset()).orElse(null);
        SyntaxToken keyword = outline != null ? outline.token(TokenKind.SCENARIO_OUTLINE_KEYWORD) : null;
        if (outline == null || keyword == null || outline.node(NodeKind.EXAMPLES) != null) {
            return List.of();
        }
        Set<String> names = new LinkedHashSet<>();
        // each as the parameter writes it, a pipe escaped in its cell, as ADD_OUTLINE_COLUMN adds it
        for (OutlineParameter parameter : ScenarioOutlines.parameters(tree, outline)) {
            if (!parameter.name().isBlank()) {
                names.add(parameter.name());
            }
        }
        GherkinDialect dialect = ScenarioRefactorings.dialect(tree, outline);
        if (names.isEmpty()) {
            String scenario = dialect.defaultScenarioKeyword();
            return List.of(new Fix(Kind.CHANGE_TO_SCENARIO, Diagnostic.argumentMap("keyword", scenario), diagnostic,
                    List.of(TextEdit.replace(keyword.offset(), keyword.end(), scenario)), true));
        }
        List<String> columns = new ArrayList<>(names.size());
        List<String> blanks = new ArrayList<>(names.size());
        for (String name : names) {
            columns.add(ScenarioRefactorings.cell(name));
            blanks.add("");
        }
        String text = tree.text();
        String eol = ScenarioRefactorings.eol(text);
        String margin = ScenarioRefactorings.margin(text, keyword.offset()) + "  ";
        StringBuilder examples = new StringBuilder(eol).append(eol).append(margin)
                .append(dialect.defaultExamplesKeyword()).append(':');
        ScenarioRefactorings.appendTable(examples, List.of(columns, blanks), margin + "  ", eol);
        return List.of(new Fix(Kind.ADD_EXAMPLES, Diagnostic.argumentMap("columns", String.join(", ", names)),
                diagnostic, List.of(TextEdit.insert(ScenarioRefactorings.trimmedEnd(text, outline),
                        examples.toString())), true));
    }

    // ------------------------------------------------------------------------------------------------
    // REPLACE_STEP_VALUE
    // ------------------------------------------------------------------------------------------------

    private static List<Fix> replaceStepValue(SyntaxTree tree, Diagnostic diagnostic) {
        Map<String, String> a = diagnostic.arguments();
        String value = a.getOrDefault("value", "");
        String sample = a.getOrDefault("sample", "");
        // an outline step's problem is at the step, for a row's value; that is fixed in the row
        if (sample.isEmpty() || !tree.text().substring(diagnostic.offset(), diagnostic.end()).equals(value)) {
            return List.of();
        }
        Map<String, String> arguments = new LinkedHashMap<>();
        arguments.put("value", value);
        arguments.put("parameterType", a.getOrDefault("parameterType", ""));
        arguments.put("sample", sample);
        return List.of(new Fix(Kind.REPLACE_STEP_VALUE, arguments, diagnostic,
                List.of(TextEdit.replace(diagnostic.offset(), diagnostic.end(), sample)), false));
    }

    // ------------------------------------------------------------------------------------------------
    // META_TAG_ATTRIBUTE_INVALID
    // ------------------------------------------------------------------------------------------------

    /** How many constants of an enum are offered at most. */
    private static final int MAX_CONSTANTS = 10;

    /**
     * Replaces an enum attribute's value with its constants: those like the value first, the one most like it
     * preferred when no other is as like it, then the others as the enum declares them. A value written in quotes
     * keeps its quotes; one written any other way, such as a variable, is left alone.
     */
    private static List<Fix> replaceAttributeValue(SyntaxTree tree, Diagnostic diagnostic) {
        List<String> allowed = diagnostic.list("allowed");
        String found = diagnostic.arguments().getOrDefault("found", "");
        String written = tree.text().substring(diagnostic.offset(), diagnostic.end());
        int from;
        int to;
        if (written.equals(found)) {
            from = diagnostic.offset();
            to = diagnostic.end();
        } else if (written.length() >= 2 && (written.charAt(0) == '"' || written.charAt(0) == '\'')
                && written.charAt(written.length() - 1) == written.charAt(0)
                && written.substring(1, written.length() - 1).equals(found)) {
            from = diagnostic.offset() + 1;
            to = diagnostic.end() - 1;
        } else {
            return List.of();
        }
        if (allowed.isEmpty() || found.isEmpty()) {
            return List.of();
        }
        List<NameSimilarity.CandidateMatch> raw = new ArrayList<>();
        for (String constant : allowed) {
            NameSimilarity.addCandidateMatch(raw, found, constant, false);
        }
        List<NameSimilarity.CandidateMatch> close = NameSimilarity.topMatches(raw, found, true);
        Set<String> offered = new LinkedHashSet<>();
        close.forEach(match -> offered.add(match.candidate()));
        for (String constant : allowed) {
            if (offered.size() == MAX_CONSTANTS) {
                break;
            }
            if (!constant.equals(found)) {
                offered.add(constant);
            }
        }
        String tag = diagnostic.arguments().getOrDefault("tag", "");
        String attribute = diagnostic.arguments().getOrDefault("attribute", "");
        List<Fix> fixes = new ArrayList<>(offered.size());
        for (String constant : offered) {
            boolean preferred = fixes.isEmpty() && !close.isEmpty()
                    && NameSimilarity.isUnambiguousBest(close.getFirst(), close);
            fixes.add(new Fix(Kind.REPLACE_ATTRIBUTE_VALUE,
                    Diagnostic.argumentMap("tag", tag, "attribute", attribute, "from", found, "to", constant),
                    diagnostic, List.of(TextEdit.replace(from, to, constant)), preferred));
        }
        return List.copyOf(fixes);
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

    static TextEdit promoteExtendedEdit(SyntaxTree tree, SyntaxNode feature) {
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
    // ADD_REQUIRED_TAG
    // ------------------------------------------------------------------------------------------------

    private static List<Fix> addRequiredTag(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        String tagName = diagnostic.arguments().get("tag");
        MetaTarget target = metaTarget(diagnostic.arguments().get("target"));
        TagType type = tagName != null ? language.tagType(tagName).orElse(null) : null;
        if (type == null || target == null) {
            return List.of();
        }
        // the innermost element that may carry the tag: the one missing it, then those enclosing it
        SyntaxNode carrier = null;
        for (MetaTarget candidate : selfAndEnclosing(target)) {
            if (carrier == null && type.targets().contains(candidate)) {
                carrier = findEnclosing(tree, diagnostic.offset(), nodeKind(candidate));
            }
        }
        SyntaxToken keyword = carrier != null ? carrier.keyword() : null;
        if (keyword == null) {
            return List.of();
        }
        String text = tree.text();
        int lineStart = tree.lineStart(tree.line(keyword.offset()));
        if (!onlyHorizontalSpace(text, lineStart, keyword.offset())) {
            return List.of();
        }
        String tag = AttributeFixes.requiredTagText(type);
        String line = text.substring(lineStart, keyword.offset()) + tag + detectEol(text);
        List<TextEdit> edits = new ArrayList<>(2);
        SyntaxNode feature = findEnclosing(tree, diagnostic.offset(), NodeKind.FEATURE);
        TextEdit header = tag.indexOf('(') >= 0 && feature != null && !tree.extended(feature)
                ? promoteExtendedEdit(tree, feature) : null;
        if (header != null && header.offset() == lineStart && header.end() == lineStart) {
            // two insertions at one place: one edit, the header first
            edits.add(TextEdit.insert(lineStart, header.replacement() + line));
        } else {
            if (header != null) {
                edits.add(header);
            }
            edits.add(TextEdit.insert(lineStart, line));
        }
        return List.of(new Fix(Kind.ADD_REQUIRED_TAG, Diagnostic.argumentMap("tag", type.name()), diagnostic, edits,
                true));
    }

    private static @Nullable MetaTarget metaTarget(@Nullable String name) {
        for (MetaTarget target : MetaTarget.values()) {
            if (target.name().equals(name)) {
                return target;
            }
        }
        return null;
    }

    /** {@code target}, then the kinds of element that may enclose it, innermost first. */
    private static List<MetaTarget> selfAndEnclosing(MetaTarget target) {
        return switch (target) {
            case EXAMPLES -> List.of(MetaTarget.EXAMPLES, MetaTarget.SCENARIO, MetaTarget.RULE, MetaTarget.FEATURE);
            case SCENARIO -> List.of(MetaTarget.SCENARIO, MetaTarget.RULE, MetaTarget.FEATURE);
            case RULE -> List.of(MetaTarget.RULE, MetaTarget.FEATURE);
            case FEATURE -> List.of(MetaTarget.FEATURE);
        };
    }

    private static NodeKind nodeKind(MetaTarget target) {
        return switch (target) {
            case FEATURE -> NodeKind.FEATURE;
            case RULE -> NodeKind.RULE;
            case SCENARIO -> NodeKind.SCENARIO;
            case EXAMPLES -> NodeKind.EXAMPLES;
        };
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
        MetaTarget target = TagCompletions.targetForTag(tree, tagNode);
        Set<String> existingNonRepeatable = TagCompletions.existingTagNamesOnTarget(language, tree, tagNode);

        List<NameSimilarity.CandidateMatch> rawMatches = new ArrayList<>();
        for (TagType type : language.tagTypes()) {
            if (target != null && !type.targets().contains(target)) {
                continue;
            }
            if (!type.repeatable() && existingNonRepeatable.contains(type.name().toLowerCase(Locale.ROOT))) {
                continue;
            }
            NameSimilarity.addCandidateMatch(rawMatches, unknownName, type.name(), false);
            for (String alias : type.aliases()) {
                NameSimilarity.addCandidateMatch(rawMatches, unknownName, alias, true);
            }
        }

        List<NameSimilarity.CandidateMatch> top = NameSimilarity.topMatches(rawMatches, unknownName, false);
        List<Fix> fixes = new ArrayList<>(top.size() + 1);
        for (int i = 0; i < top.size(); i++) {
            NameSimilarity.CandidateMatch match = top.get(i);
            boolean preferred = i == 0 && NameSimilarity.isUnambiguousBest(match, top);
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
        return pipes >= 2 && Objects.equals(lastNonTrivia, lastPipe) ? lastPipe : null;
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
    // Tree & text helpers
    // ------------------------------------------------------------------------------------------------

    static @Nullable SyntaxNode findTagNode(SyntaxTree tree, Diagnostic diagnostic) {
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

    static @Nullable SyntaxNode findEnclosing(SyntaxTree tree, int offset, NodeKind kind) {
        List<SyntaxNode> path = tree.nodesAt(Math.min(offset, tree.text().length()));
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).kind() == kind) {
                return path.get(i);
            }
        }
        return null;
    }

    static String resolvedTagName(Diagnostic diagnostic, SyntaxNode tagNode) {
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

    static @Nullable SyntaxElement positionalValue(SyntaxNode arguments) {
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

    static TextEdit removeSpanCleanly(SyntaxTree tree, int start, int end) {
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

    static boolean onlyHorizontalSpace(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!isHorizontalSpace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    static int skipHorizontalSpace(String text, int from, int limit) {
        int at = from;
        while (at < limit && isHorizontalSpace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    private static boolean isHorizontalSpace(char c) {
        return c == ' ' || c == '\t';
    }

    static int lineEndOffset(String text, int lineStart) {
        int at = lineStart;
        while (at < text.length() && text.charAt(at) != '\n' && text.charAt(at) != '\r') {
            at++;
        }
        return at;
    }

    static int afterLineBreak(String text, int lineEnd) {
        if (lineEnd >= text.length()) {
            return text.length();
        }
        if (text.charAt(lineEnd) == '\r' && lineEnd + 1 < text.length() && text.charAt(lineEnd + 1) == '\n') {
            return lineEnd + 2;
        }
        return lineEnd + 1;
    }

    static String detectEol(String text) {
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
