package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Shared editor completions for Extended Gherkin: {@code @Meta} tag names (filtered by target element and
 * repeatability), tag attributes (including {@code @AliasFor}), enum/boolean/nested-tag values, Scenario Outline
 * {@code <column>} parameters, {@code ${...}}/{@code #{...}} variables, DocString content types, file directives, and
 * active dialect keywords at line start.
 *
 * @since 0.1.0
 */
public final class Completions {

    /** What kind of construct a completion item inserts. */
    public enum Kind {
        /** A tag name, after {@code @}. */
        TAG,
        /** An attribute name inside a tag's arguments. */
        ATTRIBUTE,
        /** An attribute value, such as an enum constant or {@code true}. */
        VALUE,
        /** An outline parameter, {@code <column>}, from the Examples. */
        PARAMETER,
        /** A variable inside {@code ${...}} or {@code #{...}}. */
        VARIABLE,
        /** A header directive, {@code # language:} or {@code # extended:}, or its value. */
        DIRECTIVE,
        /** A keyword of the dialect, such as {@code Scenario:} or {@code Given}. */
        KEYWORD,
        /** A DocString content type after the opening fence, such as {@code json}. */
        DOCSTRING_TYPE,
        /** The text of a step definition. */
        STEP
    }

    /**
     * One completion candidate with its replacement range {@code [offset, end)}.
     *
     * @param kind          item kind
     * @param label         short text displayed in the completion menu
     * @param insertText    text spliced into {@code [offset, end)}
     * @param detail        compact type or context summary
     * @param documentation longer explanation, if any
     * @param deprecated    whether the suggested item is deprecated
     * @param offset        start UTF-16 offset of the text replaced by {@code insertText}, inclusive
     * @param end           end UTF-16 offset of the text replaced by {@code insertText}, exclusive
     * @param tabStops      the parts of {@code insertText} an editor lets the user fill in after inserting it, in
     *                      order, not overlapping; empty when the text is final
     * @param tail          a short hint an editor shows right after the label, such as a tag's attributes
     *                      {@code (team: String)} or {@code default}; empty when there is none
     */
    public record Item(Kind kind, String label, String insertText, String detail, String documentation,
                       boolean deprecated, int offset, int end, List<TabStop> tabStops, String tail) {

        /**
         * @throws NullPointerException     if any object component is {@code null}
         * @throws IllegalArgumentException if {@code [offset, end)} is not a valid range, or a tab stop is outside
         *                                  {@code insertText}, out of order or overlaps another
         */
        public Item {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(insertText, "insertText");
            Objects.requireNonNull(detail, "detail");
            Objects.requireNonNull(documentation, "documentation");
            Objects.requireNonNull(tail, "tail");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
            tabStops = List.copyOf(Objects.requireNonNull(tabStops, "tabStops"));
            int previousEnd = 0;
            for (TabStop stop : tabStops) {
                if (stop.offset() < previousEnd || stop.end() > insertText.length()) {
                    throw new IllegalArgumentException("Tab stop " + stop.offset() + ".." + stop.end()
                            + " is out of order or outside the inserted text");
                }
                previousEnd = stop.end();
            }
        }

        /**
         * An item with no tail.
         *
         * @param kind          item kind
         * @param label         short text displayed in the completion menu
         * @param insertText    text spliced into {@code [offset, end)}
         * @param detail        compact type or context summary
         * @param documentation longer explanation, if any
         * @param deprecated    whether the suggested item is deprecated
         * @param offset        start UTF-16 offset of the replaced text, inclusive
         * @param end           end UTF-16 offset of the replaced text, exclusive
         * @param tabStops      the parts of {@code insertText} to fill in after inserting it, in order
         */
        public Item(Kind kind, String label, String insertText, String detail, String documentation,
                    boolean deprecated, int offset, int end, List<TabStop> tabStops) {
            this(kind, label, insertText, detail, documentation, deprecated, offset, end, tabStops, "");
        }

        /**
         * An item whose inserted text is final, with no tab stops.
         *
         * @param kind          item kind
         * @param label         short text displayed in the completion menu
         * @param insertText    text spliced into {@code [offset, end)}
         * @param detail        compact type or context summary
         * @param documentation longer explanation, if any
         * @param deprecated    whether the suggested item is deprecated
         * @param offset        start UTF-16 offset of the replaced text, inclusive
         * @param end           end UTF-16 offset of the replaced text, exclusive
         */
        public Item(Kind kind, String label, String insertText, String detail, String documentation,
                    boolean deprecated, int offset, int end) {
            this(kind, label, insertText, detail, documentation, deprecated, offset, end, List.of(), "");
        }

        /**
         * @return the {@link TextEdit} applying this completion
         */
        public TextEdit textEdit() {
            return TextEdit.replace(offset, end, insertText);
        }
    }

    /**
     * A part of an item's inserted text the user fills in, such as a step argument: the editor selects it after
     * inserting the item and moves to the next one on Tab.
     *
     * @param offset  start UTF-16 offset in {@link Item#insertText()}, inclusive
     * @param end     end UTF-16 offset in {@link Item#insertText()}, exclusive; equal to {@code offset} for an empty
     *                stop, such as the body of a DocString
     * @param name    what the part stands for, such as a step parameter's name
     * @param choices values the editor may offer for it, such as an enum's constants or an outline's
     *                {@code <column>}s; empty when any value goes
     */
    public record TabStop(int offset, int end, String name, List<String> choices) {

        /**
         * @throws NullPointerException     if a component is {@code null}
         * @throws IllegalArgumentException if {@code [offset, end)} is not a valid range
         */
        public TabStop {
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
            Objects.requireNonNull(name, "name");
            choices = List.copyOf(Objects.requireNonNull(choices, "choices"));
        }
    }

    private Completions() {}

    /**
     * Computes completion candidates at {@code offset} in {@code tree}.
     *
     * @param language configured language rules, tags, dialects, DocString types, value syntax and variables
     * @param tree     parsed syntax tree
     * @param offset   0-based UTF-16 cursor offset
     * @return completion candidates in display order; none for an offset outside the text
     */
    public static List<Item> at(GherkinLanguage language, SyntaxTree tree, int offset) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(tree, "tree");
        String text = tree.text();
        if (offset < 0 || offset > text.length()) {
            return List.of();
        }
        int cursor = offset;
        int line = tree.line(cursor);
        int lineStart = tree.lineStart(line);
        int lineEnd = lineEndOffset(text, lineStart);

        // 1. Placeholders and expressions (${...} / #{...}) can sit inside steps, names, tables, DocStrings, and tags
        List<Item> valueItems = ValueCompletions.completeValueExpression(language, tree, text, lineStart, lineEnd, cursor);
        if (!valueItems.isEmpty()) {
            return List.copyOf(valueItems);
        }

        // 2. Inside a tag (@Name, attributes, values, nested tags)
        Optional<TagContext> tagContext = TagContext.at(tree, cursor);
        if (tagContext.isPresent()) {
            return List.copyOf(TagCompletions.completeTag(language, tree, tagContext.get(), cursor));
        }

        // 3. Scenario Outline <parameter>
        List<Item> parameterItems = completeOutlineParameter(tree, text, lineStart, lineEnd, cursor);
        if (!parameterItems.isEmpty()) {
            return List.copyOf(parameterItems);
        }

        // 4. DocString opening fence content type ("""json / ```sql)
        List<Item> docStringItems = completeDocStringType(language, tree, text, lineStart, lineEnd, cursor);
        if (!docStringItems.isEmpty()) {
            return List.copyOf(docStringItems);
        }

        // 5. File header directives (# extended: true / # language: xx)
        List<Item> directiveItems = completeDirectives(language, tree, text, lineStart, lineEnd, cursor);
        if (!directiveItems.isEmpty()) {
            return List.copyOf(directiveItems);
        }

        // 6. Step definitions on a step line after its step keyword
        List<Item> stepItems = completeSteps(language, tree, text, line, lineStart, cursor);
        if (!stepItems.isEmpty()) {
            return List.copyOf(stepItems);
        }

        // 7. Active dialect keywords at line start
        return List.copyOf(KeywordCompletions.completeKeywords(language, tree, text, lineStart, cursor));
    }

    // ------------------------------------------------------------------------------------------------
    // Scenario Outline <parameter>
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeOutlineParameter(SyntaxTree tree, String text, int lineStart, int lineEnd,
                                                         int cursor) {
        Optional<SyntaxNode> outlineOpt = ScenarioOutlines.at(tree, cursor);
        if (outlineOpt.isEmpty() || cursor <= lineStart) {
            return List.of();
        }
        SyntaxNode outline = outlineOpt.get();
        List<SyntaxNode> path = tree.nodesAt(Math.max(0, cursor - 1));
        for (SyntaxNode node : path) {
            if (node.kind() == NodeKind.EXAMPLES || node.kind() == NodeKind.TAGS) {
                return List.of();
            }
        }
        int ltOffset = -1;
        for (int i = cursor - 1; i >= lineStart; i--) {
            char c = text.charAt(i);
            if (c == '<') {
                ltOffset = i;
                break;
            }
            if (c == '>') {
                return List.of();
            }
        }
        if (ltOffset < 0) {
            return List.of();
        }
        String prefix = text.substring(ltOffset + 1, cursor);
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        int replaceEnd = cursor;
        for (int i = cursor; i < lineEnd; i++) {
            char c = text.charAt(i);
            if (c == '>') {
                replaceEnd = i + 1;
                break;
            }
            if (c == '<' || c == '\n' || c == '\r') {
                break;
            }
        }
        List<ScenarioOutlines.Column> columns = ScenarioOutlines.columns(tree, outline);
        if (columns.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<Item> items = new ArrayList<>();
        for (ScenarioOutlines.Column column : columns) {
            String name = column.name();
            if (name.isEmpty() || !seen.add(name)) {
                continue;
            }
            if (lowerPrefix.isEmpty() || name.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                items.add(new Item(
                        Kind.PARAMETER,
                        "<" + name + ">",
                        "<" + name + ">",
                        "Outline parameter",
                        previewColumnValues(tree, outline, name),
                        false,
                        ltOffset,
                        replaceEnd));
            }
        }
        return items;
    }

    static String previewColumnValues(SyntaxTree tree, SyntaxNode outline, String columnName) {
        boolean foundColumn = false;
        List<String> values = new ArrayList<>();
        for (SyntaxElement child : outline.rawChildren()) {
            if (!(child instanceof SyntaxNode examples) || examples.kind() != NodeKind.EXAMPLES) {
                continue;
            }
            SyntaxNode table = examples.node(NodeKind.DATA_TABLE);
            if (table == null) {
                continue;
            }
            List<SyntaxNode> rows = table.nodes(NodeKind.ROW);
            if (rows.isEmpty()) {
                continue;
            }
            List<String> headers = TableCells.of(tree, rows.get(0));
            int colIdx = headers.indexOf(columnName);
            if (colIdx < 0) {
                continue;
            }
            foundColumn = true;
            for (int r = 1; r < rows.size(); r++) {
                List<String> cells = TableCells.of(tree, rows.get(r));
                if (colIdx < cells.size()) {
                    values.add(cells.get(colIdx));
                }
            }
        }
        if (!foundColumn) {
            return "No Examples column `" + columnName + "` found.";
        }
        if (values.isEmpty()) {
            return "Examples column `" + columnName + "` (no data rows).";
        }
        int limit = Math.min(values.size(), 8);
        String preview = String.join(", ", values.subList(0, limit));
        if (values.size() > limit) {
            preview += ", ... (" + values.size() + " rows)";
        }
        return "Values from Examples: " + preview;
    }

    // ------------------------------------------------------------------------------------------------
    // DocString content types
    // ------------------------------------------------------------------------------------------------

    private static final List<String> DEFAULT_DOCSTRING_TYPES = List.of("json", "xml", "sql");

    private static List<Item> completeDocStringType(GherkinLanguage language, SyntaxTree tree, String text,
                                                      int lineStart, int lineEnd, int cursor) {
        int start = skipHorizontalSpace(text, lineStart, cursor);
        if (start + 3 > lineEnd) {
            return List.of();
        }
        String fence = text.startsWith("\"\"\"", start) ? "\"\"\"" : text.startsWith("```", start) ? "```" : null;
        if (fence == null || cursor < start + 3) {
            return List.of();
        }
        SyntaxNode docNode = null;
        List<SyntaxNode> path = tree.nodesAt(start);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).kind() == NodeKind.DOC_STRING) {
                docNode = path.get(i);
                break;
            }
        }
        if (docNode != null) {
            SyntaxToken opening = docNode.token(TokenKind.DOCSTRING_FENCE);
            if (opening != null && opening.offset() != start) {
                return List.of();
            }
        }
        int afterFence = start + 3;
        int replaceStart = skipHorizontalSpace(text, afterFence, cursor);
        String prefix = text.substring(replaceStart, cursor).toLowerCase(Locale.ROOT);
        List<String> candidates = language.docStringTypes().isEmpty()
                ? DEFAULT_DOCSTRING_TYPES
                : language.docStringTypes();

        List<Item> items = new ArrayList<>();
        for (String contentType : candidates) {
            if (prefix.isEmpty() || contentType.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                items.add(new Item(
                        Kind.DOCSTRING_TYPE,
                        contentType,
                        contentType,
                        "DocString content type",
                        "DocString language injection (" + contentType + ")",
                        false,
                        replaceStart,
                        lineEnd));
            }
        }
        return items;
    }

    // ------------------------------------------------------------------------------------------------
    // Directives (# extended: true / # language: ...)
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeDirectives(GherkinLanguage language, SyntaxTree tree, String text,
                                                   int lineStart, int lineEnd, int cursor) {
        int hashOffset = skipHorizontalSpace(text, lineStart, cursor);
        if (hashOffset >= cursor || text.charAt(hashOffset) != '#') {
            return List.of();
        }
        List<SyntaxNode> path = tree.nodesAt(hashOffset);
        for (int i = path.size() - 1; i >= 0; i--) {
            NodeKind kind = path.get(i).kind();
            if (kind == NodeKind.DOC_STRING || kind == NodeKind.RULE || kind == NodeKind.BACKGROUND
                    || kind == NodeKind.SCENARIO || kind == NodeKind.EXAMPLES || kind == NodeKind.DESCRIPTION) {
                return List.of();
            }
            if (kind == NodeKind.FEATURE) {
                SyntaxToken kw = path.get(i).keyword();
                if (kw != null && kw.offset() <= hashOffset) {
                    return List.of();
                }
            }
        }
        String typed = text.substring(hashOffset + 1, cursor).stripLeading().toLowerCase(Locale.ROOT);
        List<Item> items = new ArrayList<>();
        if (typed.isEmpty() || "extended: true".startsWith(typed)) {
            items.add(new Item(
                    Kind.DIRECTIVE,
                    "# extended: true",
                    "# extended: true",
                    "Extended Gherkin directive",
                    "Enables Extended Gherkin annotation tags, nested tags, and multiple features per file.",
                    false,
                    hashOffset,
                    lineEnd));
        }
        for (GherkinDialect dialect : language.dialects().dialects()) {
            String directive = "language: " + dialect.languageCode();
            if (typed.isEmpty() || directive.toLowerCase(Locale.ROOT).startsWith(typed)) {
                items.add(new Item(
                        Kind.DIRECTIVE,
                        "# " + directive,
                        "# " + directive,
                        dialect.name() + " (" + dialect.nativeName() + ")",
                        "Sets the Gherkin dialect to " + dialect.name() + ".",
                        false,
                        hashOffset,
                        lineEnd));
            }
        }
        return items;
    }

    // ------------------------------------------------------------------------------------------------
    // Step definitions
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeSteps(GherkinLanguage language, SyntaxTree tree, String text,
                                            int line, int lineStart, int cursor) {
        List<StepType> stepTypes = language.stepTypes();
        if (stepTypes.isEmpty() || text.isEmpty()) {
            return List.of();
        }
        int back = cursor;
        while (back > lineStart && (text.charAt(back - 1) == ' ' || text.charAt(back - 1) == '\t')) {
            back--;
        }
        int probe = Math.max(lineStart, Math.min(back > 0 ? back - 1 : 0, text.length() - 1));
        SyntaxNode stepNode = null;
        for (SyntaxNode node : tree.nodesAt(probe)) {
            if (node.kind() == NodeKind.STEP) {
                stepNode = node;
            }
        }
        if (stepNode == null) {
            return List.of();
        }
        SyntaxToken kw = stepNode.keyword();
        if (kw == null || tree.line(kw.offset()) != line || cursor <= kw.end()) {
            return List.of();
        }
        StepKeyword rawKw = kw.kind().stepKeyword();
        StepKeyword effective;
        if (rawKw == StepKeyword.GIVEN || rawKw == StepKeyword.WHEN || rawKw == StepKeyword.THEN) {
            effective = rawKw;
        } else if (rawKw == StepKeyword.AND || rawKw == StepKeyword.BUT) {
            effective = KeywordCompletions.previousStepKeyword(tree, lineStart);
        } else {
            effective = null;
        }

        int replaceStart = skipHorizontalSpace(text, kw.end(), cursor);
        String typed = text.substring(replaceStart, cursor);
        String lowerTyped = typed.toLowerCase(Locale.ROOT);
        List<String> outlineColumns = ScenarioOutlines.at(tree, cursor)
                .map(outline -> ScenarioOutlines.columns(tree, outline).stream()
                        .map(ScenarioOutlines.Column::name)
                        .filter(name -> !name.isEmpty())
                        .distinct()
                        .toList())
                .orElse(List.of());
        String block = blockIndent(text, lineStart, stepNode, cursor);

        // steps for the keyword first; those for another keyword still match it, with a warning
        List<Item> prefixMatches = new ArrayList<>();
        List<Item> substringMatches = new ArrayList<>();
        List<Item> otherPrefixMatches = new ArrayList<>();
        List<Item> otherSubstringMatches = new ArrayList<>();
        for (StepType stepType : stepTypes) {
            boolean forKeyword = stepType.kind().matches(effective);
            StepTemplates.Shape shape = StepTemplates.shape(stepType, language.parameterTypes());
            String plainText = cleanStepInsertText(stepType);
            String lowerPattern = stepType.pattern().toLowerCase(Locale.ROOT);
            String lowerPlain = plainText.toLowerCase(Locale.ROOT);
            boolean starts = lowerTyped.isEmpty() || lowerPlain.startsWith(lowerTyped)
                    || lowerPattern.startsWith(lowerTyped) || (shape != null && shape.startsWith(typed));
            boolean contains = !starts && (lowerPlain.contains(lowerTyped) || lowerPattern.contains(lowerTyped));
            if (!starts && !contains) {
                continue;
            }
            String insertText = plainText;
            List<TabStop> tabStops = List.of();
            if (shape != null) {
                StepTemplates.Insertion insertion = StepTemplates.insertion(shape, starts ? typed : "", outlineColumns);
                insertText = insertion.text();
                tabStops = insertion.tabStops();
            }
            if (block != null) {
                List<TabStop> withBlock = new ArrayList<>(tabStops);
                switch (stepType.argument()) {
                    case DOC_STRING -> {
                        insertText += "\n" + block + "\"\"\"\n" + block;
                        withBlock.add(new TabStop(insertText.length(), insertText.length(), "content", List.of()));
                        insertText += "\n" + block + "\"\"\"";
                    }
                    case DATA_TABLE -> {
                        StringBuilder table = new StringBuilder(insertText);
                        appendTable(table, withBlock, block, stepType.table());
                        insertText = table.toString();
                    }
                    case NONE, ANY -> {
                        // no block to add
                    }
                }
                tabStops = withBlock;
            }
            Item item = new Item(
                    Kind.STEP,
                    stepType.pattern(),
                    insertText,
                    stepDetail(stepType),
                    stepType.description(),
                    stepType.deprecated(),
                    replaceStart,
                    cursor,
                    tabStops);
            if (starts) {
                (forKeyword ? prefixMatches : otherPrefixMatches).add(item);
            } else {
                (forKeyword ? substringMatches : otherSubstringMatches).add(item);
            }
        }
        prefixMatches.addAll(substringMatches);
        prefixMatches.addAll(otherPrefixMatches);
        prefixMatches.addAll(otherSubstringMatches);
        return prefixMatches;
    }

    /**
     * Appends the DataTable a step expects: its header from the glue and a row to fill in, a tab stop per cell, or
     * for a transposed table a row per name with a cell to fill in; a single cell to fill in when no header is known.
     */
    private static void appendTable(StringBuilder text, List<TabStop> stops, String indent, StepType.TableHeader header) {
        List<String> names = header.isEmpty() ? List.of("column") : header.names();
        if (header.transposed()) {
            int width = names.stream().mapToInt(String::length).max().orElse(0);
            for (String name : names) {
                text.append('\n').append(indent).append("| ").append(name)
                        .append(" ".repeat(width - name.length())).append(" | ");
                stops.add(new TabStop(text.length(), text.length() + "value".length(), name, List.of()));
                text.append("value |");
            }
            return;
        }
        if (!header.isEmpty()) {
            text.append('\n').append(indent).append('|');
            for (String name : names) {
                text.append(' ').append(name).append(" |");
            }
        }
        text.append('\n').append(indent).append('|');
        for (String name : names) {
            text.append(' ');
            stops.add(new TabStop(text.length(), text.length() + name.length(), name, List.of()));
            text.append(name).append(" |");
        }
    }

    /**
     * The indent of a DocString or DataTable a completed step would get, or null when the step already has one or
     * text follows the cursor on its line.
     */
    private static @Nullable String blockIndent(String text, int lineStart, SyntaxNode stepNode, int cursor) {
        if (stepNode.node(NodeKind.DOC_STRING) != null || stepNode.node(NodeKind.DATA_TABLE) != null) {
            return null;
        }
        int lineEnd = lineEndOffset(text, lineStart);
        if (!text.substring(cursor, lineEnd).isBlank()) {
            return null;
        }
        int nextLine = lineEnd;
        while (nextLine < text.length() && (text.charAt(nextLine) == '\n' || text.charAt(nextLine) == '\r')) {
            nextLine++;
        }
        String following = text.substring(nextLine, lineEndOffset(text, nextLine)).strip();
        if (following.startsWith("\"\"\"") || following.startsWith("```") || following.startsWith("|")) {
            return null;
        }
        int indentEnd = skipHorizontalSpace(text, lineStart, cursor);
        return text.substring(lineStart, indentEnd) + "  ";
    }

    private static String cleanStepInsertText(StepType stepType) {
        String pattern = stepType.pattern();
        if (stepType.patternKind() != StepType.PatternKind.REGEX) {
            return pattern;
        }
        int start = pattern.startsWith("^") ? 1 : 0;
        int end = pattern.endsWith("$") && endSafeUnescaped(pattern) ? pattern.length() - 1 : pattern.length();
        return start < end ? pattern.substring(start, end) : pattern;
    }

    private static boolean endSafeUnescaped(String pattern) {
        if (pattern.length() < 2) {
            return false;
        }
        int backslashes = 0;
        for (int i = pattern.length() - 2; i >= 0 && pattern.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return (backslashes % 2) == 0;
    }

    private static String stepDetail(StepType stepType) {
        StringBuilder out = new StringBuilder();
        out.append(stepType.kind().name());
        switch (stepType.argument()) {
            case DATA_TABLE -> out.append(" [DataTable]");
            case DOC_STRING -> out.append(" [DocString]");
            case NONE, ANY -> {
                // no extra marker
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------------

    private static int lineEndOffset(String text, int lineStart) {
        int i = lineStart;
        while (i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
            i++;
        }
        return i;
    }

    static int skipHorizontalSpace(String text, int from, int limit) {
        int i = from;
        while (i < limit && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }
}
