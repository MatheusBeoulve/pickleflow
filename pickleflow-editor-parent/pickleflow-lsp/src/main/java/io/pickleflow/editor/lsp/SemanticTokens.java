package io.pickleflow.editor.lsp;

import io.pickleflow.gherkin.syntax.Highlights;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.eclipse.lsp4j.SemanticTokenModifiers;
import org.eclipse.lsp4j.SemanticTokenTypes;
import org.eclipse.lsp4j.SemanticTokensLegend;

import java.util.ArrayList;
import java.util.List;

/** Encodes {@link Highlights.Highlight} runs into LSP delta-encoded semantic token arrays. */
final class SemanticTokens {

    static final List<String> TOKEN_TYPES = List.of(
            SemanticTokenTypes.Keyword,
            SemanticTokenTypes.Function,
            SemanticTokenTypes.String,
            SemanticTokenTypes.Operator,
            SemanticTokenTypes.Decorator,
            SemanticTokenTypes.Property,
            SemanticTokenTypes.Number,
            SemanticTokenTypes.Variable,
            SemanticTokenTypes.EnumMember,
            SemanticTokenTypes.Comment,
            SemanticTokenTypes.Macro,
            SemanticTokenTypes.Type,
            SemanticTokenTypes.TypeParameter,
            SemanticTokenTypes.Regexp);

    static final List<String> TOKEN_MODIFIERS = List.of(
            SemanticTokenModifiers.Declaration,
            SemanticTokenModifiers.Documentation,
            SemanticTokenModifiers.Readonly);

    static final SemanticTokensLegend LEGEND = new SemanticTokensLegend(TOKEN_TYPES, TOKEN_MODIFIERS);

    private static final int OMITTED = -1;

    private static final int IDX_KEYWORD = 0;
    private static final int IDX_FUNCTION = 1;
    private static final int IDX_STRING = 2;
    private static final int IDX_OPERATOR = 3;
    private static final int IDX_DECORATOR = 4;
    private static final int IDX_PROPERTY = 5;
    private static final int IDX_NUMBER = 6;
    private static final int IDX_VARIABLE = 7;
    private static final int IDX_ENUM_MEMBER = 8;
    private static final int IDX_COMMENT = 9;
    private static final int IDX_MACRO = 10;
    private static final int IDX_TYPE = 11;
    private static final int IDX_TYPE_PARAMETER = 12;
    private static final int IDX_REGEXP = 13;

    private static final int MOD_DECLARATION = 1;
    private static final int MOD_DOCUMENTATION = 1 << 1;
    private static final int MOD_READONLY = 1 << 2;

    private SemanticTokens() {}

    static org.eclipse.lsp4j.SemanticTokens encode(SyntaxTree tree, List<Highlights.Highlight> highlights) {
        List<Integer> data = new ArrayList<>(highlights.size() * 5);
        int prevLine = 0;
        int prevChar = 0;
        for (Highlights.Highlight run : highlights) {
            int typeIndex = tokenTypeIndex(run.kind());
            if (typeIndex == OMITTED) {
                continue;
            }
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
            data.add(typeIndex);
            data.add(tokenModifiers(run.kind()));
            prevLine = line;
            prevChar = col;
        }
        return new org.eclipse.lsp4j.SemanticTokens(data);
    }

    private static int tokenTypeIndex(Highlights.Kind kind) {
        return switch (kind) {
            case KEYWORD -> IDX_KEYWORD;
            case NAME -> IDX_FUNCTION;
            case DESCRIPTION, COMMENT -> IDX_COMMENT;
            case STEP_TEXT -> OMITTED;
            case PUNCTUATION, DOCSTRING_FENCE -> IDX_OPERATOR;
            case TAG -> IDX_DECORATOR;
            case TAG_ATTRIBUTE, PLACEHOLDER -> IDX_PROPERTY;
            case STRING, CELL, DOCSTRING_TEXT -> IDX_STRING;
            case NUMBER -> IDX_NUMBER;
            case WORD -> IDX_ENUM_MEMBER;
            case DIRECTIVE -> IDX_MACRO;
            case DOCSTRING_CONTENT_TYPE -> IDX_TYPE;
            case OUTLINE_PARAMETER -> IDX_TYPE_PARAMETER;
            case STEP_ARGUMENT -> IDX_VARIABLE;
            case EXPRESSION -> IDX_REGEXP;
        };
    }

    private static int tokenModifiers(Highlights.Kind kind) {
        return switch (kind) {
            case NAME -> MOD_DECLARATION;
            case DESCRIPTION -> MOD_DOCUMENTATION;
            case STEP_ARGUMENT, PLACEHOLDER -> MOD_READONLY;
            default -> 0;
        };
    }
}
