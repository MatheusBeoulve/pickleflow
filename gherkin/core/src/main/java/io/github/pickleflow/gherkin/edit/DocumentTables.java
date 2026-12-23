package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.syntax.GherkinFormatter;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxElement;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TableCells;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import io.github.pickleflow.gherkin.syntax.TokenKind;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Step and table mutations on a {@link DocumentState}.
 */
final class DocumentTables {

    private DocumentTables() {}

    static DocumentState setStepText(DocumentState state, SyntaxNode step, String newText) {
        if (DocumentState.breaks(newText)) {
            throw new GherkinException("Cannot set step text to '" + newText + "': it holds a line break");
        }
        SyntaxTree tree = state.tree();
        SyntaxToken keyword = Objects.requireNonNull(step.keyword(), "step has keyword");
        SyntaxToken stepText = step.token(TokenKind.STEP_TEXT);
        if (stepText != null) {
            if (newText.isEmpty()) {
                return state.apply(TextEdit.delete(keyword.end(), stepText.end()));
            }
            return state.apply(TextEdit.replace(stepText.offset(), stepText.end(), newText));
        }
        if (newText.isEmpty()) {
            return state;
        }
        int lineEnd = state.lineEndOffset(tree.line(keyword.offset()));
        return state.apply(TextEdit.replace(keyword.end(), lineEnd, " " + newText));
    }

    static DocumentState setStepKeyword(DocumentState state, SyntaxNode step, String rawKeyword) {
        String trimmed = rawKeyword.strip();
        if (trimmed.isEmpty() || DocumentState.breaks(trimmed)) {
            throw new GherkinException("Invalid step keyword '" + rawKeyword + "'");
        }
        SyntaxToken oldKeyword = Objects.requireNonNull(step.keyword(), "step has keyword");
        SyntaxToken stepText = step.token(TokenKind.STEP_TEXT);
        String replacement = trimmed;
        if (stepText != null && oldKeyword.end() == stepText.offset()
                && Character.isLetterOrDigit(trimmed.charAt(trimmed.length() - 1))) {
            replacement = trimmed + " ";
        }
        return state.apply(TextEdit.replace(oldKeyword.offset(), oldKeyword.end(), replacement));
    }

    static DocumentState addStepToNode(DocumentState state, SyntaxNode feature, SyntaxNode parent, StepNode step) {
        if (DocumentState.breaks(step.text())) {
            throw new GherkinException("Cannot write step '" + step.text() + "': it holds a line break");
        }
        SyntaxTree tree = state.tree();
        String eol = state.eol();
        GherkinDialect dialect = tree.dialect(feature);
        SyntaxToken parentKeyword = Objects.requireNonNull(parent.keyword(), "parent has keyword");
        String stepIndent = state.lineIndent(parentKeyword.offset()) + state.indentUnit();
        String argIndent = stepIndent + state.indentUnit();

        String kw = step.rawKeyword() != null && !step.rawKeyword().isBlank()
                ? step.rawKeyword().strip()
                : dialect.defaultStepKeyword(step.keyword()).strip();
        StringBuilder rendered = new StringBuilder();
        rendered.append(stepIndent).append(step.text().isEmpty() ? kw : kw + " " + step.text()).append(eol);

        DocString docString = step.docString();
        DataTable dataTable = step.dataTable();
        if (docString != null) {
            rendered.append(renderDocString(state, docString, argIndent));
        } else if (dataTable != null && !dataTable.rows().isEmpty()) {
            rendered.append(GherkinFormatter.formatTable(escapeRows(dataTable.rows()), argIndent, eol));
        }

        List<SyntaxNode> existingSteps = parent.nodes(NodeKind.STEP);
        SyntaxElement anchor;
        if (!existingSteps.isEmpty()) {
            anchor = existingSteps.get(existingSteps.size() - 1);
        } else {
            SyntaxNode description = parent.node(NodeKind.DESCRIPTION);
            anchor = description != null ? description : parentKeyword;
        }
        int lastLine = tree.line(anchor.end() - 1);
        int insertAt = state.afterLineBreak(lastLine);
        String prefix = state.endsWithBreak(insertAt) ? "" : eol;
        if (!state.endsWithBreak(insertAt) && rendered.toString().endsWith(eol)) {
            rendered.setLength(rendered.length() - eol.length());
        }
        return state.apply(TextEdit.insert(insertAt, prefix + rendered));
    }

    static DocumentState setTableCell(DocumentState state, SyntaxNode table, int rowIndex, int columnIndex,
                                      String value) {
        List<SyntaxNode> rowNodes = table.nodes(NodeKind.ROW);
        if (rowIndex < 0 || rowIndex >= rowNodes.size()) {
            throw new GherkinException("No table row at index " + rowIndex);
        }
        List<List<String>> rows = readTableRows(state.tree(), rowNodes);
        List<String> targetRow = rows.get(rowIndex);
        if (columnIndex < 0 || columnIndex >= targetRow.size()) {
            throw new GherkinException("No table column at index " + columnIndex);
        }
        targetRow.set(columnIndex, value);
        return rewriteTable(state, table, rowNodes, rows, -1);
    }

    static DocumentState addTableRow(DocumentState state, SyntaxNode table, List<String> cells) {
        List<SyntaxNode> rowNodes = table.nodes(NodeKind.ROW);
        List<List<String>> rows = readTableRows(state.tree(), rowNodes);
        if (!rows.isEmpty() && cells.size() != rows.get(0).size()) {
            throw new GherkinException("Expected " + rows.get(0).size() + " cells but got " + cells.size());
        }
        List<String> copy = new ArrayList<>(cells.size());
        for (String cell : cells) {
            copy.add(Objects.requireNonNull(cell, "cell"));
        }
        rows.add(copy);
        return rewriteTable(state, table, rowNodes, rows, -1);
    }

    static DocumentState removeTableRow(DocumentState state, SyntaxNode table, int rowIndex, boolean keepHeader) {
        SyntaxTree tree = state.tree();
        List<SyntaxNode> rowNodes = table.nodes(NodeKind.ROW);
        if (rowIndex < (keepHeader ? 1 : 0) || rowIndex >= rowNodes.size()) {
            throw new GherkinException("No table row at index " + rowIndex);
        }
        List<List<String>> rows = readTableRows(tree, rowNodes);
        rows.remove(rowIndex);
        if (rows.isEmpty()) {
            int start = tree.lineStart(tree.line(table.offset()));
            int end = state.afterLineBreak(tree.line(table.end() - 1));
            return state.apply(TextEdit.delete(start, end));
        }
        return rewriteTable(state, table, rowNodes, rows, rowIndex);
    }

    private static List<List<String>> readTableRows(SyntaxTree tree, List<SyntaxNode> rowNodes) {
        List<List<String>> rows = new ArrayList<>(rowNodes.size());
        for (SyntaxNode rowNode : rowNodes) {
            rows.add(new ArrayList<>(TableCells.of(tree, rowNode)));
        }
        return rows;
    }

    private static DocumentState rewriteTable(DocumentState state, SyntaxNode table, List<SyntaxNode> oldRowNodes,
                                              List<List<String>> rows, int removedRowIndex) {
        SyntaxTree tree = state.tree();
        String eol = state.eol();
        List<List<String>> escapedRows = escapeRows(rows);
        String margin = state.lineIndent(table.offset());
        if (!hasComments(table)) {
            int start = tree.lineStart(tree.line(table.offset()));
            int lastLine = tree.line(table.end() - 1);
            int end = state.afterLineBreak(lastLine);
            boolean hadTrailingBreak = end > state.lineEndOffset(lastLine);
            String formatted = GherkinFormatter.formatTable(escapedRows, margin, eol);
            if (!hadTrailingBreak && formatted.endsWith(eol)) {
                formatted = formatted.substring(0, formatted.length() - eol.length());
            }
            return state.apply(TextEdit.replace(start, end, formatted));
        }
        // Preserve any comments sitting between rows inside the table
        String formattedAll = GherkinFormatter.formatTable(escapedRows, margin, eol);
        List<String> formattedLines = DocumentState.splitLines(formattedAll);
        List<TextEdit> edits = new ArrayList<>();
        int newIdx = 0;
        for (int oldIdx = 0; oldIdx < oldRowNodes.size(); oldIdx++) {
            SyntaxNode oldRow = oldRowNodes.get(oldIdx);
            int rowLine = tree.line(oldRow.offset());
            if (oldIdx == removedRowIndex) {
                edits.add(TextEdit.delete(tree.lineStart(rowLine), state.afterLineBreak(rowLine)));
            } else {
                int rowStart = tree.lineStart(rowLine);
                int rowEnd = state.lineEndOffset(tree.line(oldRow.end() - 1));
                edits.add(TextEdit.replace(rowStart, rowEnd, formattedLines.get(newIdx++)));
            }
        }
        if (newIdx < formattedLines.size()) {
            SyntaxNode lastRow = oldRowNodes.get(oldRowNodes.size() - 1);
            int insertAt = state.afterLineBreak(tree.line(lastRow.end() - 1));
            StringBuilder extra = new StringBuilder();
            if (!state.endsWithBreak(insertAt)) {
                extra.append(eol);
            }
            for (int i = newIdx; i < formattedLines.size(); i++) {
                extra.append(formattedLines.get(i)).append(eol);
            }
            edits.add(TextEdit.insert(insertAt, extra.toString()));
        }
        return state.apply(edits);
    }

    private static String renderDocString(DocumentState state, DocString docString, String margin) {
        String eol = state.eol();
        String fence = docString.delimiter();
        String escapedFence = "\\" + fence.charAt(0) + "\\" + fence.charAt(1) + "\\" + fence.charAt(2);
        StringBuilder out = new StringBuilder();
        out.append(margin).append(fence)
                .append(docString.contentType() != null ? docString.contentType().strip() : "")
                .append(eol);
        String content = docString.content();
        boolean indented = false;
        var language = state.docStringLanguages().find(docString.contentType());
        if (language.isPresent()) {
            try {
                var formatted = language.get().format(content, margin.length());
                if (formatted.isPresent()) {
                    content = formatted.get();
                    indented = true;
                }
            } catch (RuntimeException ignored) {
                // keep as written
            }
        }
        if (!content.isEmpty()) {
            int pos = 0;
            int len = content.length();
            while (true) {
                int lineEnd = DocumentState.nextLineBreak(content, pos);
                String row = content.substring(pos, lineEnd).replace(fence, escapedFence);
                if (row.isBlank()) {
                    out.append(eol);
                } else {
                    if (!indented) {
                        out.append(margin);
                    }
                    out.append(row).append(eol);
                }
                if (lineEnd >= len) {
                    break;
                }
                pos = DocumentState.advanceLineBreak(content, lineEnd);
            }
        }
        out.append(margin).append(fence).append(eol);
        return out.toString();
    }

    private static List<List<String>> escapeRows(List<List<String>> rows) {
        List<List<String>> escapedRows = new ArrayList<>(rows.size());
        for (List<String> row : rows) {
            List<String> escaped = new ArrayList<>(row.size());
            for (String cell : row) {
                escaped.add(escapeCell(cell));
            }
            escapedRows.add(escaped);
        }
        return escapedRows;
    }

    private static String escapeCell(String value) {
        return value.replace("\\", "\\\\").replace("|", "\\|").replace("\r", "\\r").replace("\n", "\\n");
    }

    private static boolean hasComments(SyntaxNode node) {
        for (SyntaxElement child : node.children()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.COMMENT) {
                return true;
            }
        }
        return false;
    }
}
