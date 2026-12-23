package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Refactorings of the scenarios of a Feature or Rule, each keeping what runs as it was:
 * <ul>
 *   <li>{@link #moveToBackground} moves the steps every scenario starts with into the Background;</li>
 *   <li>{@link #inlineBackground} copies a Background's steps into the start of each scenario it runs before, and
 *       removes it;</li>
 *   <li>{@link #mergeIntoOutline} merges the scenarios that differ only in their values, quoted strings and numbers,
 *       into one Scenario Outline, each scenario becoming a row of its Examples.</li>
 * </ul>
 * Each returns the edits that make it, to apply together, or none where it does not apply.
 *
 * @since 0.1.0
 */
public final class ScenarioRefactorings {

    /** The column holding each merged scenario's name, when their names differ. */
    static final String NAME_COLUMN = "scenario";

    private static final Set<NodeKind> CONTAINERS = Set.of(NodeKind.FEATURE, NodeKind.RULE);

    private ScenarioRefactorings() {}

    /**
     * Moves the steps every scenario of the Feature or Rule at {@code offset} starts with to the end of its
     * Background, creating one before its first scenario if it has none. A remaining first step written with
     * {@code And} or {@code But} takes the keyword it stood for. Every scenario keeps at least one step of its own,
     * and an outline's step naming a column stays. A Feature with Rules is left alone, as its Background also runs
     * before the Rules' own.
     *
     * @param tree   a syntax tree
     * @param offset an offset in its text, such as a cursor's, inside the Feature or Rule
     * @return the edits, or none
     */
    public static List<TextEdit> moveToBackground(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        SyntaxNode container = innermost(tree, offset, CONTAINERS);
        if (container == null || (container.kind() == NodeKind.FEATURE && !container.nodes(NodeKind.RULE).isEmpty())) {
            return List.of();
        }
        List<SyntaxNode> scenarios = container.nodes(NodeKind.SCENARIO);
        if (scenarios.size() < 2) {
            return List.of();
        }
        String text = tree.text();
        int shared = sharedLeadingSteps(text, scenarios);
        if (shared == 0) {
            return List.of();
        }
        String eol = eol(text);
        List<TextEdit> edits = new ArrayList<>();
        for (SyntaxNode scenario : scenarios) {
            List<SyntaxNode> steps = scenario.nodes(NodeKind.STEP);
            edits.add(TextEdit.delete(lineStart(tree, steps.get(0).offset()),
                    nextLineStart(tree, trimmedEnd(text, steps.get(shared - 1)))));
            TextEdit keyword = primaryKeyword(steps.subList(0, shared), steps.get(shared));
            if (keyword != null) {
                edits.add(keyword);
            }
        }
        List<SyntaxNode> firstSteps = scenarios.get(0).nodes(NodeKind.STEP);
        int blockStart = lineStart(tree, firstSteps.get(0).offset());
        String block = text.substring(blockStart, trimmedEnd(text, firstSteps.get(shared - 1)));
        String stepMargin = margin(text, firstSteps.get(0).offset());

        SyntaxNode background = container.node(NodeKind.BACKGROUND);
        if (background != null) {
            List<SyntaxNode> backgroundSteps = background.nodes(NodeKind.STEP);
            String target = backgroundSteps.isEmpty()
                    ? margin(text, keywordOffset(background)) + "  "
                    : margin(text, backgroundSteps.get(0).offset());
            edits.add(TextEdit.insert(trimmedEnd(text, background), eol + reindent(block, stepMargin, target, eol)));
        } else {
            SyntaxNode first = scenarios.get(0);
            String keyword = dialect(tree, container).defaultBackgroundKeyword();
            edits.add(TextEdit.insert(lineStart(tree, first.offset()),
                    margin(text, keywordOffset(first)) + keyword + ':' + eol + block + eol + eol));
        }
        return List.copyOf(edits);
    }

    /**
     * Copies the steps of the Background at {@code offset} into the start of each scenario it runs before, and
     * removes it. A Background with a description is left alone, as is a Feature's when one of its Rules has a
     * Background of its own, which runs between the two.
     *
     * @param tree   a syntax tree
     * @param offset an offset in its text, such as a cursor's, inside the Background
     * @return the edits, or none
     */
    public static List<TextEdit> inlineBackground(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        SyntaxNode background = innermost(tree, offset, Set.of(NodeKind.BACKGROUND));
        if (background == null || background.node(NodeKind.DESCRIPTION) != null) {
            return List.of();
        }
        SyntaxNode container = innermost(tree, background.offset(), CONTAINERS);
        if (container == null) {
            return List.of();
        }
        List<SyntaxNode> scenarios = new ArrayList<>(container.nodes(NodeKind.SCENARIO));
        for (SyntaxNode rule : container.nodes(NodeKind.RULE)) {
            if (rule.node(NodeKind.BACKGROUND) != null) {
                return List.of();
            }
            scenarios.addAll(rule.nodes(NodeKind.SCENARIO));
        }
        if (scenarios.isEmpty()) {
            return List.of();
        }
        String text = tree.text();
        String eol = eol(text);
        List<TextEdit> edits = new ArrayList<>();
        List<SyntaxNode> steps = background.nodes(NodeKind.STEP);
        if (!steps.isEmpty()) {
            String block = text.substring(lineStart(tree, steps.get(0).offset()),
                    trimmedEnd(text, steps.get(steps.size() - 1)));
            String stepMargin = margin(text, steps.get(0).offset());
            for (SyntaxNode scenario : scenarios) {
                SyntaxNode first = scenario.node(NodeKind.STEP);
                if (first != null) {
                    edits.add(TextEdit.insert(lineStart(tree, first.offset()),
                            reindent(block, stepMargin, margin(text, first.offset()), eol) + eol));
                } else {
                    edits.add(TextEdit.insert(headerEnd(text, scenario),
                            eol + reindent(block, stepMargin, margin(text, keywordOffset(scenario)) + "  ", eol)));
                }
            }
        }
        edits.add(removal(tree, background));
        return List.copyOf(edits);
    }

    /**
     * Merges the Scenario at {@code offset} and the other Scenarios of its Feature or Rule that differ from it only
     * in their values into one Scenario Outline, where it is. A value is a quoted string or a number in a step's
     * text; one that differs becomes a {@code <value>} column (a string keeping its quotes), and each scenario a row
     * of the Examples. When their names differ, the outline is named {@code <scenario>} after a column of them, so
     * each example keeps its scenario's name. Scenarios merge only with the same tags, description, keywords, tables
     * and DocStrings.
     *
     * @param tree   a syntax tree
     * @param offset an offset in its text, such as a cursor's, inside the Scenario
     * @return the edits, or none
     */
    public static List<TextEdit> mergeIntoOutline(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        SyntaxNode scenario = innermost(tree, offset, Set.of(NodeKind.SCENARIO));
        if (scenario == null || ScenarioOutlines.isOutline(scenario)) {
            return List.of();
        }
        SyntaxNode container = innermost(tree, scenario.offset(), CONTAINERS);
        SyntaxToken keyword = scenario.token(TokenKind.SCENARIO_KEYWORD);
        if (container == null || keyword == null) {
            return List.of();
        }
        String text = tree.text();
        Shape shape = Shape.of(text, scenario);
        List<SyntaxNode> group = new ArrayList<>();
        List<Shape> shapes = new ArrayList<>();
        for (SyntaxNode candidate : container.nodes(NodeKind.SCENARIO)) {
            if (ScenarioOutlines.isOutline(candidate)) {
                continue;
            }
            Shape other = candidate == scenario ? shape : Shape.of(text, candidate);
            if (other.template().equals(shape.template())) {
                group.add(candidate);
                shapes.add(other);
            }
        }
        List<Integer> varying = new ArrayList<>();
        for (int slot = 0; slot < shape.values().size(); slot++) {
            for (Shape other : shapes) {
                if (!other.values().get(slot).value().equals(shape.values().get(slot).value())) {
                    varying.add(slot);
                    break;
                }
            }
        }
        if (group.size() < 2 || varying.isEmpty()) {
            return List.of();
        }
        boolean named = false;
        for (Shape other : shapes) {
            named |= !other.name().equals(shape.name());
        }
        List<String> columns = new ArrayList<>();
        if (named) {
            columns.add(NAME_COLUMN);
        }
        for (int i = 0; i < varying.size(); i++) {
            columns.add(varying.size() == 1 ? "value" : "value" + (i + 1));
        }

        // the outline: this scenario, its keyword, name and differing values replaced
        GherkinDialect dialect = dialect(tree, container);
        int end = trimmedEnd(text, scenario);
        List<TextEdit> inner = new ArrayList<>();
        inner.add(TextEdit.replace(keyword.offset(), keyword.end(), dialect.defaultScenarioOutlineKeyword()));
        if (named) {
            SyntaxToken name = scenario.token(TokenKind.NAME);
            SyntaxToken colon = scenario.token(TokenKind.COLON);
            if (name != null) {
                inner.add(TextEdit.replace(name.offset(), name.end(), '<' + NAME_COLUMN + '>'));
            } else if (colon != null) {
                inner.add(TextEdit.insert(colon.end(), " <" + NAME_COLUMN + '>'));
            } else {
                return List.of();
            }
        }
        for (int i = 0; i < varying.size(); i++) {
            Value value = shape.values().get(varying.get(i));
            inner.add(TextEdit.replace(value.offset(), value.end(), '<' + columns.get(named ? i + 1 : i) + '>'));
        }
        String outline = TextEdit.apply(text.substring(0, end), inner).substring(keyword.offset());

        List<List<String>> rows = new ArrayList<>();
        rows.add(columns);
        for (Shape other : shapes) {
            List<String> row = new ArrayList<>();
            if (named) {
                row.add(cell(other.name()));
            }
            for (int slot : varying) {
                row.add(cell(other.values().get(slot).value()));
            }
            rows.add(row);
        }
        String eol = eol(text);
        String examplesMargin = margin(text, keyword.offset()) + "  ";
        StringBuilder replacement = new StringBuilder(outline)
                .append(eol).append(eol).append(examplesMargin).append(dialect.defaultExamplesKeyword()).append(':');
        appendTable(replacement, rows, examplesMargin + "  ", eol);

        List<TextEdit> edits = new ArrayList<>();
        edits.add(TextEdit.replace(keyword.offset(), end, replacement.toString()));
        List<TextEdit> removals = new ArrayList<>();
        for (SyntaxNode other : group) {
            if (other != scenario) {
                removals.add(removal(tree, other));
            }
        }
        edits.addAll(merged(removals));
        return List.copyOf(edits);
    }

    /**
     * How many steps every scenario starts with alike, each keeping one of its own; an outline's step naming a
     * column ends them.
     */
    private static int sharedLeadingSteps(String text, List<SyntaxNode> scenarios) {
        List<List<SyntaxNode>> steps = new ArrayList<>();
        int limit = Integer.MAX_VALUE;
        for (SyntaxNode scenario : scenarios) {
            List<SyntaxNode> own = scenario.nodes(NodeKind.STEP);
            steps.add(own);
            limit = Math.min(limit, own.size() - 1);
        }
        int shared = 0;
        while (shared < limit) {
            String first = normalized(text, steps.get(0).get(shared));
            for (int i = 0; i < scenarios.size(); i++) {
                SyntaxNode step = steps.get(i).get(shared);
                if (!normalized(text, step).equals(first)
                        || (ScenarioOutlines.isOutline(scenarios.get(i)) && step.text().matches("(?s).*<[^<>]+>.*"))) {
                    return shared;
                }
            }
            shared++;
        }
        return shared;
    }

    /**
     * Gives {@code next}, when written with {@code And} or {@code But}, the keyword it stood for: the last
     * {@code Given}, {@code When} or {@code Then} of {@code moved}.
     */
    private static @Nullable TextEdit primaryKeyword(List<SyntaxNode> moved, SyntaxNode next) {
        SyntaxToken keyword = next.keyword();
        if (keyword == null || (keyword.kind() != TokenKind.AND_KEYWORD && keyword.kind() != TokenKind.BUT_KEYWORD)) {
            return null;
        }
        for (int i = moved.size() - 1; i >= 0; i--) {
            SyntaxToken primary = moved.get(i).keyword();
            if (primary != null && (primary.kind() == TokenKind.GIVEN_KEYWORD
                    || primary.kind() == TokenKind.WHEN_KEYWORD || primary.kind() == TokenKind.THEN_KEYWORD)) {
                return TextEdit.replace(keyword.offset(), keyword.end(), primary.text());
            }
        }
        return null;
    }

    /**
     * What makes scenarios mergeable, and their values.
     *
     * @param template everything but their names and values: tags, keywords, description, step texts with each
     *                 value's place marked, tables and DocStrings, each line stripped
     * @param name     their name
     * @param values   the values of their steps' texts, in text order
     */
    private record Shape(String template, String name, List<Value> values) {

        static Shape of(String text, SyntaxNode scenario) {
            StringBuilder template = new StringBuilder();
            List<Value> values = new ArrayList<>();
            SyntaxNode tags = scenario.node(NodeKind.TAGS);
            template.append(tags == null ? "" : strippedLines(tags.text())).append('\n');
            SyntaxNode description = scenario.node(NodeKind.DESCRIPTION);
            template.append(description == null ? "" : strippedLines(description.text())).append('\n');
            for (SyntaxNode step : scenario.nodes(NodeKind.STEP)) {
                SyntaxToken keyword = step.keyword();
                SyntaxToken stepText = step.token(TokenKind.STEP_TEXT);
                template.append(keyword == null ? "" : keyword.text().strip()).append(' ');
                if (stepText != null) {
                    template.append(Value.scan(stepText, values));
                    template.append(strippedLines(text.substring(stepText.end(), trimmedEnd(text, step))));
                }
                template.append('\n');
            }
            SyntaxToken name = scenario.token(TokenKind.NAME);
            return new Shape(template.toString(), name == null ? "" : name.text().strip(), List.copyOf(values));
        }
    }

    /**
     * A value in a step's text: a quoted string, whose value is between its quotes, or a number.
     *
     * @param value  what it is, as written
     * @param offset where that starts
     * @param end    where it ends
     */
    private record Value(String value, int offset, int end) {

        /** Adds the values of {@code stepText} to {@code values}, and returns its text each value marked in. */
        static String scan(SyntaxToken stepText, List<Value> values) {
            String text = stepText.text();
            StringBuilder template = new StringBuilder();
            int i = 0;
            while (i < text.length()) {
                char c = text.charAt(i);
                int close = (c == '"' || (c == '\'' && boundaryBefore(text, i))) ? closingQuote(text, i) : -1;
                int number = close < 0 && boundaryBefore(text, i) ? numberEnd(text, i) : -1;
                if (close > 0) {
                    values.add(new Value(text.substring(i + 1, close), stepText.offset() + i + 1,
                            stepText.offset() + close));
                    template.append(c).append('\u0000').append(c);
                    i = close + 1;
                } else if (number > 0) {
                    values.add(new Value(text.substring(i, number), stepText.offset() + i, stepText.offset() + number));
                    template.append('\u0001');
                    i = number;
                } else {
                    template.append(c);
                    i++;
                }
            }
            return template.toString();
        }

        /** The index of the quote closing the one at {@code open}, a single quote only before a boundary; or -1. */
        private static int closingQuote(String text, int open) {
            char quote = text.charAt(open);
            for (int i = open + 1; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\\') {
                    i++;
                } else if (c == quote && (quote == '"' || boundaryAfter(text, i + 1))) {
                    return i;
                }
            }
            return -1;
        }

        /** The end of the number at {@code start}, standing on its own, or -1. */
        private static int numberEnd(String text, int start) {
            int i = start;
            if (i < text.length() && text.charAt(i) == '-') {
                i++;
            }
            int digits = i;
            while (i < text.length() && Character.isDigit(text.charAt(i))) {
                i++;
            }
            if (i == digits) {
                return -1;
            }
            if (i + 1 < text.length() && text.charAt(i) == '.' && Character.isDigit(text.charAt(i + 1))) {
                i++;
                do {
                    i++;
                } while (i < text.length() && Character.isDigit(text.charAt(i)));
            }
            return boundaryAfter(text, i) ? i : -1;
        }

        private static boolean boundaryBefore(String text, int i) {
            return i == 0 || Character.isWhitespace(text.charAt(i - 1)) || text.charAt(i - 1) == '(';
        }

        private static boolean boundaryAfter(String text, int i) {
            if (i >= text.length() || Character.isWhitespace(text.charAt(i))) {
                return true;
            }
            char c = text.charAt(i);
            if (c == '.') {
                return i + 1 >= text.length() || Character.isWhitespace(text.charAt(i + 1));
            }
            return ",;:!?)".indexOf(c) >= 0;
        }
    }

    /** A value as an Examples cell: its pipes and backslashes escaped. */
    private static String cell(String value) {
        return value.replace("\\", "\\\\").replace("|", "\\|");
    }

    private static void appendTable(StringBuilder out, List<List<String>> rows, String margin, String eol) {
        int[] widths = new int[rows.get(0).size()];
        for (List<String> row : rows) {
            for (int i = 0; i < row.size(); i++) {
                widths[i] = Math.max(widths[i], row.get(i).codePointCount(0, row.get(i).length()));
            }
        }
        for (List<String> row : rows) {
            out.append(eol).append(margin).append('|');
            for (int i = 0; i < row.size(); i++) {
                String value = row.get(i);
                out.append(' ').append(value)
                        .append(" ".repeat(widths[i] - value.codePointCount(0, value.length()))).append(" |");
            }
        }
    }

    /**
     * Removes {@code node}'s lines and the blank lines after it, or, when nothing follows, the blank lines before
     * it.
     */
    private static TextEdit removal(SyntaxTree tree, SyntaxNode node) {
        String text = tree.text();
        int start = lineStart(tree, node.offset());
        int end = nextLineStart(tree, trimmedEnd(text, node));
        while (end < text.length() && text.substring(end, nextLineStart(tree, end)).isBlank()) {
            end = nextLineStart(tree, end);
        }
        if (end >= text.length()) {
            end = text.length();
            while (start > 0) {
                int previous = lineStart(tree, start - 1);
                if (!text.substring(previous, start).isBlank()) {
                    break;
                }
                start = previous;
            }
        }
        return TextEdit.delete(start, end);
    }

    /** {@code deletions} as non-overlapping edits, those touching or overlapping joined. */
    private static List<TextEdit> merged(List<TextEdit> deletions) {
        List<TextEdit> sorted = new ArrayList<>(deletions);
        sorted.sort(Comparator.comparingInt(TextEdit::offset));
        List<TextEdit> merged = new ArrayList<>();
        for (TextEdit edit : sorted) {
            TextEdit last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (last != null && edit.offset() <= last.end()) {
                merged.set(merged.size() - 1, TextEdit.delete(last.offset(), Math.max(last.end(), edit.end())));
            } else {
                merged.add(edit);
            }
        }
        return merged;
    }

    /** {@code block}'s lines moved from {@code from} to {@code to}; a line less indented is put at {@code to}. */
    private static String reindent(String block, String from, String to, String eol) {
        if (from.equals(to)) {
            return block;
        }
        List<String> lines = new ArrayList<>();
        for (String line : block.split("\r?\n", -1)) {
            if (line.isBlank()) {
                lines.add(line);
            } else if (line.startsWith(from)) {
                lines.add(to + line.substring(from.length()));
            } else {
                lines.add(to + line.stripLeading());
            }
        }
        return String.join(eol, lines);
    }

    /** Where a scenario's header, and its description if it has one, end. */
    private static int headerEnd(String text, SyntaxNode scenario) {
        SyntaxNode description = scenario.node(NodeKind.DESCRIPTION);
        if (description != null) {
            return trimmedEnd(text, description);
        }
        int end = keywordOffset(scenario);
        while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') {
            end++;
        }
        return end;
    }

    private static int keywordOffset(SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        return keyword != null ? keyword.offset() : node.offset();
    }

    private static @Nullable SyntaxNode innermost(SyntaxTree tree, int offset, Set<NodeKind> kinds) {
        if (offset < 0 || offset > tree.text().length()) {
            return null;
        }
        Set<Integer> candidates = new LinkedHashSet<>(List.of(offset, Math.max(0, offset - 1)));
        for (int at : candidates) {
            List<SyntaxNode> path = tree.nodesAt(at);
            for (int i = path.size() - 1; i >= 0; i--) {
                if (kinds.contains(path.get(i).kind())) {
                    return path.get(i);
                }
            }
        }
        return null;
    }

    private static GherkinDialect dialect(SyntaxTree tree, SyntaxNode container) {
        SyntaxNode feature = container.kind() == NodeKind.FEATURE
                ? container
                : innermost(tree, container.offset(), Set.of(NodeKind.FEATURE));
        return feature != null ? tree.dialect(feature) : GherkinDialect.ENGLISH;
    }

    private static String normalized(String text, SyntaxNode node) {
        return strippedLines(text.substring(node.offset(), trimmedEnd(text, node)));
    }

    private static String strippedLines(String text) {
        StringBuilder out = new StringBuilder();
        for (String line : text.split("\r?\n", -1)) {
            if (!line.isBlank()) {
                out.append(line.strip()).append('\n');
            }
        }
        return out.toString();
    }

    private static String eol(String text) {
        return GherkinFormatter.Options.preservingLineSeparator(text).lineSeparator();
    }

    private static String margin(String text, int offset) {
        int start = offset;
        while (start > 0 && text.charAt(start - 1) != '\n' && text.charAt(start - 1) != '\r') {
            start--;
        }
        int end = start;
        while (end < offset && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end++;
        }
        return text.substring(start, end);
    }

    private static int lineStart(SyntaxTree tree, int offset) {
        return tree.lineStart(tree.line(offset));
    }

    /** The start of the line after the one holding {@code offset}, or the text's end. */
    private static int nextLineStart(SyntaxTree tree, int offset) {
        int line = tree.line(offset);
        return line < tree.lineCount() ? tree.lineStart(line + 1) : tree.text().length();
    }

    private static int trimmedEnd(String text, SyntaxNode node) {
        int end = node.end();
        while (end > node.offset() && Character.isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        return end;
    }
}
