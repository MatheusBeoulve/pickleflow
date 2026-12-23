package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The Scenario Outlines of a tree, for editors: their {@code <column>} parameters and the Examples columns they name,
 * to complete a parameter, go from one to its column, or write an Examples table from the parameters.
 *
 * <p>An outline is a scenario with Examples, as the model reads it, or one written with the outline keyword while its
 * Examples are still to come.</p>
 *
 * @since 0.1.0
 */
public final class ScenarioOutlines {

    /**
     * A column header of an outline's Examples.
     *
     * @param name   the column's name
     * @param offset where its header cell is
     * @param end    where the header cell ends
     */
    public record Column(String name, int offset, int end) {

        /**
         * @throws IllegalArgumentException if the range is not one
         */
        public Column {
            Objects.requireNonNull(name, "name");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
        }
    }

    /**
     * All Examples header declarations and {@code <placeholder>} usages of a Scenario Outline column.
     *
     * @param name         the column name
     * @param declarations matching header cells across the outline's Examples tables
     * @param usages       matching {@code <name>} parameters in the outline
     */
    public record PlaceholderReferences(String name, List<Column> declarations, List<OutlineParameter> usages) {

        /**
         * @throws NullPointerException if any component is {@code null}
         */
        public PlaceholderReferences {
            Objects.requireNonNull(name, "name");
            declarations = List.copyOf(Objects.requireNonNull(declarations, "declarations"));
            usages = List.copyOf(Objects.requireNonNull(usages, "usages"));
        }

        /**
         * Returns non-overlapping edits renaming every declaration and {@code <placeholder>} usage to {@code newName}.
         *
         * @param newName replacement column name without {@code <}, {@code >}, {@code |}, or line breaks
         * @return edits in document order
         */
        public List<TextEdit> renameEdits(String newName) {
            Objects.requireNonNull(newName, "newName");
            if (!isColumnName(newName)) {
                throw new IllegalArgumentException("Invalid outline column name: " + newName);
            }
            String trimmed = newName.strip();
            List<TextEdit> edits = new ArrayList<>(declarations.size() + usages.size());
            for (Column col : declarations) {
                edits.add(TextEdit.replace(col.offset(), col.end(), trimmed));
            }
            for (OutlineParameter usage : usages) {
                edits.add(TextEdit.replace(usage.offset() + 1, usage.end() - 1, trimmed));
            }
            edits.sort(Comparator.comparingInt(TextEdit::offset));
            return List.copyOf(edits);
        }
    }

    private ScenarioOutlines() {}

    /**
     * @param name a column name, surrounding whitespace aside
     * @return whether it can name a column: it is not blank, and has no {@code <}, {@code >}, {@code |} or line break,
     *         which would end its {@code <column>}s or its header cell
     */
    public static boolean isColumnName(String name) {
        String trimmed = Objects.requireNonNull(name, "name").strip();
        return !trimmed.isEmpty() && trimmed.chars().noneMatch(c -> c == '\n' || c == '\r' || c == '<' || c == '>'
                || c == '|');
    }

    /**
     * @param scenario a {@link NodeKind#SCENARIO} node
     * @return whether it is an outline: it has Examples, or is written with the outline keyword
     */
    public static boolean isOutline(SyntaxNode scenario) {
        return scenario.kind() == NodeKind.SCENARIO && (scenario.node(NodeKind.EXAMPLES) != null
                || scenario.token(TokenKind.SCENARIO_OUTLINE_KEYWORD) != null);
    }

    /**
     * @param tree a syntax tree
     * @return its outlines, in text order, those inside error nodes included
     */
    public static List<SyntaxNode> all(SyntaxTree tree) {
        List<SyntaxNode> outlines = new ArrayList<>();
        collect(tree.root(), outlines);
        return outlines;
    }

    /**
     * @param tree   a syntax tree
     * @param offset an offset in its text, such as a cursor's
     * @return the outline holding it, or the one a cursor just after its last character is in; empty for an offset
     *         outside the text
     */
    public static Optional<SyntaxNode> at(SyntaxTree tree, int offset) {
        if (offset < 0 || offset > tree.text().length()) {
            return Optional.empty();
        }
        for (int at : new int[]{offset, Math.max(0, offset - 1)}) {
            List<SyntaxNode> path = tree.nodesAt(at);
            for (int i = path.size() - 1; i >= 0; i--) {
                if (isOutline(path.get(i))) {
                    return Optional.of(path.get(i));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * @param tree    a syntax tree
     * @param outline one of its outlines
     * @return the {@code <column>} parameters in its name, step text, table cells and DocStrings, in text order
     */
    public static List<OutlineParameter> parameters(SyntaxTree tree, SyntaxNode outline) {
        List<OutlineParameter> parameters = new ArrayList<>();
        String source = tree.text();
        SyntaxToken name = outline.token(TokenKind.NAME);
        if (name != null) {
            OutlineParameter.find(source, name.offset(), name.end(), parameters);
        }
        for (SyntaxElement child : outline.rawChildren()) {
            if (child instanceof SyntaxNode step && step.kind() == NodeKind.STEP) {
                collectStepParameters(step, source, parameters);
                SyntaxNode docString = step.node(NodeKind.DOC_STRING);
                if (docString != null) {
                    DocStringInjection injection = DocStringInjection.of(tree, docString, DocStringLanguages.none());
                    for (OutlineParameter found : OutlineParameter.find(injection.content())) {
                        parameters.add(new OutlineParameter(found.name(), injection.documentOffset(found.offset()),
                                injection.documentOffset(found.end() - 1) + 1));
                    }
                }
            }
        }
        parameters.sort(Comparator.comparingInt(OutlineParameter::offset));
        return parameters;
    }

    /**
     * @param tree    a syntax tree
     * @param outline one of its outlines
     * @return the header cells of each of its Examples tables, in text order; an empty header cell has none
     */
    public static List<Column> columns(SyntaxTree tree, SyntaxNode outline) {
        List<Column> columns = new ArrayList<>();
        for (SyntaxElement child : outline.rawChildren()) {
            if (!(child instanceof SyntaxNode examples) || examples.kind() != NodeKind.EXAMPLES) {
                continue;
            }
            SyntaxNode table = examples.node(NodeKind.DATA_TABLE);
            SyntaxNode header = table != null ? table.node(NodeKind.ROW) : null;
            if (header == null) {
                continue;
            }
            List<String> names = TableCells.of(tree, header);
            List<SyntaxToken> pipes = new ArrayList<>();
            for (SyntaxElement headerChild : header.rawChildren()) {
                if (headerChild instanceof SyntaxToken token && token.kind() == TokenKind.PIPE) {
                    pipes.add(token);
                }
            }
            for (int i = 0; i < names.size(); i++) {
                SyntaxToken cell = cellBetween(header, pipes.get(i).end(), pipes.get(i + 1).offset());
                if (cell != null) {
                    columns.add(new Column(names.get(i), cell.offset(), cell.end()));
                }
            }
        }
        return columns;
    }

    /**
     * @param tree    a syntax tree
     * @param outline one of its outlines
     * @param name    a column name, as a parameter writes it
     * @return the header cells naming it, where a parameter's definition is
     */
    public static List<Column> columns(SyntaxTree tree, SyntaxNode outline, String name) {
        return columns(tree, outline).stream().filter(column -> column.name().equals(name)).toList();
    }

    /**
     * Resolves all header declarations and {@code <placeholder>} usages for the column or parameter at {@code offset}.
     *
     * @param tree   a syntax tree
     * @param offset 0-based UTF-16 offset in {@code tree.text()}
     * @return references for the parameter or column at {@code offset}, or empty when none is at that position
     */
    public static Optional<PlaceholderReferences> referencesAt(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        Optional<SyntaxNode> outline = at(tree, offset);
        if (outline.isEmpty()) {
            return Optional.empty();
        }
        List<Column> allColumns = columns(tree, outline.get());
        List<OutlineParameter> allParameters = parameters(tree, outline.get());
        String targetName = null;
        for (Column column : allColumns) {
            if (offset >= column.offset() && offset <= column.end()) {
                targetName = column.name();
                break;
            }
        }
        if (targetName == null) {
            for (OutlineParameter parameter : allParameters) {
                if (offset >= parameter.offset() && offset <= parameter.end()) {
                    targetName = parameter.name();
                    break;
                }
            }
        }
        if (targetName == null) {
            return Optional.empty();
        }
        String wanted = targetName;
        List<Column> declarations = allColumns.stream().filter(col -> col.name().equals(wanted)).toList();
        List<OutlineParameter> usages = allParameters.stream().filter(param -> param.name().equals(wanted)).toList();
        return Optional.of(new PlaceholderReferences(wanted, declarations, usages));
    }

    private static @Nullable SyntaxToken cellBetween(SyntaxNode row, int from, int to) {
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.CELL && token.offset() >= from
                    && token.end() <= to) {
                return token;
            }
        }
        return null;
    }

    private static void collect(SyntaxNode node, List<SyntaxNode> outlines) {
        if (isOutline(node)) {
            outlines.add(node);
            return;
        }
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxNode inner) {
                NodeKind kind = inner.kind();
                if (kind == NodeKind.FEATURE || kind == NodeKind.RULE || kind == NodeKind.SCENARIO
                        || kind == NodeKind.ERROR) {
                    collect(inner, outlines);
                }
            }
        }
    }

    private static void collectStepParameters(SyntaxNode node, String source, List<OutlineParameter> parameters) {
        for (SyntaxElement child : node.rawChildren()) {
            switch (child) {
                case SyntaxToken token when token.kind() == TokenKind.STEP_TEXT || token.kind() == TokenKind.CELL ->
                        OutlineParameter.find(source, token.offset(), token.end(), parameters);
                case SyntaxToken token -> {
                    // no outline parameters in other tokens
                }
                case SyntaxNode inner -> collectStepParameters(inner, source, parameters);
            }
        }
    }
}
