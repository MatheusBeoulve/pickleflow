package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.syntax.QuickFixes.Fix;
import io.github.pickleflow.gherkin.syntax.QuickFixes.Kind;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.github.pickleflow.gherkin.syntax.FixEdits.afterLineBreak;
import static io.github.pickleflow.gherkin.syntax.FixEdits.detectEol;
import static io.github.pickleflow.gherkin.syntax.FixEdits.lastSignificantToken;
import static io.github.pickleflow.gherkin.syntax.FixEdits.lineEndOffset;
import static io.github.pickleflow.gherkin.syntax.FixEdits.onlyHorizontalSpace;

/** The fixes of tables: a row to fit its table's columns, and an outline's Examples to hold its placeholders. */
final class TableFixes {

    private TableFixes() {}

    /**
     * Fits a row to its table's width, the cell count of its first row: a short row gets empty cells as wide as their
     * columns' first cell, after its last; a long one loses the cells past the width, preferred only when every one
     * is blank, as no value is lost then.
     */
    static List<Fix> fitRow(SyntaxTree tree, Diagnostic diagnostic) {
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
    static String cells(@Nullable String count, String noun) {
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
    static List<Fix> completeOutline(SyntaxTree tree, Diagnostic diagnostic) {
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

    static List<Fix> addOutlineColumn(SyntaxTree tree, Diagnostic diagnostic) {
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
}
