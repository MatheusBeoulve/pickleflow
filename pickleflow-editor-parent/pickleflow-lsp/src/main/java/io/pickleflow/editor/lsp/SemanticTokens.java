package io.pickleflow.editor.lsp;

import io.pickleflow.gherkin.syntax.Highlights;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.eclipse.lsp4j.SemanticTokensLegend;
import org.eclipse.lsp4j.SemanticTokenTypes;

import java.util.ArrayList;
import java.util.List;

/** Encodes {@link Highlights.Highlight} runs into LSP delta-encoded semantic token arrays. */
final class SemanticTokens {

    private static final List<String> TOKEN_TYPES = List.of(
            SemanticTokenTypes.Keyword,
            SemanticTokenTypes.Class,
            SemanticTokenTypes.String,
            SemanticTokenTypes.Operator,
            SemanticTokenTypes.Decorator,
            SemanticTokenTypes.Property,
            SemanticTokenTypes.Number,
            SemanticTokenTypes.Variable,
            SemanticTokenTypes.Comment,
            SemanticTokenTypes.Macro,
            SemanticTokenTypes.Type,
            SemanticTokenTypes.Parameter);

    static final SemanticTokensLegend LEGEND = new SemanticTokensLegend(TOKEN_TYPES, List.of());

    private static final int IDX_KEYWORD = 0;
    private static final int IDX_CLASS = 1;
    private static final int IDX_STRING = 2;
    private static final int IDX_OPERATOR = 3;
    private static final int IDX_DECORATOR = 4;
    private static final int IDX_PROPERTY = 5;
    private static final int IDX_NUMBER = 6;
    private static final int IDX_VARIABLE = 7;
    private static final int IDX_COMMENT = 8;
    private static final int IDX_MACRO = 9;
    private static final int IDX_TYPE = 10;
    private static final int IDX_PARAMETER = 11;

    private SemanticTokens() {}

    static org.eclipse.lsp4j.SemanticTokens encode(SyntaxTree tree, List<Highlights.Highlight> highlights) {
        List<Integer> data = new ArrayList<>(highlights.size() * 5);
        int prevLine = 0;
        int prevChar = 0;
        for (Highlights.Highlight run : highlights) {
            int line = tree.line(run.offset()) - 1;
            int col = tree.column(run.offset()) - 1;
            int length = run.end() - run.offset();
            if (length <= 0) {
                continue;
            }
            int deltaLine = line - prevLine;
            int deltaStart = deltaLine == 0 ? col - prevChar : col;
            data.add(deltaLine);
            data.add(deltaStart);
            data.add(length);
            data.add(tokenTypeIndex(run.kind()));
            data.add(0);
            prevLine = line;
            prevChar = col;
        }
        return new org.eclipse.lsp4j.SemanticTokens(data);
    }

    private static int tokenTypeIndex(Highlights.Kind kind) {
        return switch (kind) {
            case KEYWORD -> IDX_KEYWORD;
            case NAME -> IDX_CLASS;
            case DESCRIPTION, STEP_TEXT, CELL, DOCSTRING_TEXT -> IDX_STRING;
            case PUNCTUATION, DOCSTRING_FENCE -> IDX_OPERATOR;
            case TAG -> IDX_DECORATOR;
            case TAG_ATTRIBUTE -> IDX_PROPERTY;
            case STRING -> IDX_STRING;
            case NUMBER -> IDX_NUMBER;
            case WORD -> IDX_VARIABLE;
            case COMMENT -> IDX_COMMENT;
            case DIRECTIVE -> IDX_MACRO;
            case DOCSTRING_CONTENT_TYPE -> IDX_TYPE;
            case PLACEHOLDER, EXPRESSION, OUTLINE_PARAMETER, STEP_ARGUMENT -> IDX_PARAMETER;
        };
    }
}
