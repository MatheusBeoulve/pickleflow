package io.pickleflow.editor.intellij.gherkin;

import com.intellij.lexer.Lexer;
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase;
import com.intellij.psi.tree.IElementType;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.syntax.Highlights;
import io.pickleflow.gherkin.syntax.TokenKind;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

import static com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey;

/**
 * Maps Extended Gherkin lexer tokens and semantic highlight runs onto customizable {@link TextAttributesKey}s.
 */
public final class ExtendedGherkinSyntaxHighlighter extends SyntaxHighlighterBase {

    private final GherkinDialects dialects;

    /** A highlighter of English, the only built-in dialect, as outside a project. */
    public ExtendedGherkinSyntaxHighlighter() {
        this(GherkinDialects.standard());
    }

    /**
     * @param dialects the dialects a {@code # language:} header may name, such as a project's
     */
    public ExtendedGherkinSyntaxHighlighter(@NotNull GherkinDialects dialects) {
        this.dialects = dialects;
    }

    public static final TextAttributesKey KEYWORD = createTextAttributesKey(
            "PICKLEFLOW_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD);
    public static final TextAttributesKey NAME = createTextAttributesKey(
            "PICKLEFLOW_NAME", DefaultLanguageHighlighterColors.CLASS_NAME);
    public static final TextAttributesKey DESCRIPTION = createTextAttributesKey(
            "PICKLEFLOW_DESCRIPTION", DefaultLanguageHighlighterColors.DOC_COMMENT);
    public static final TextAttributesKey TAG = createTextAttributesKey(
            "PICKLEFLOW_TAG", DefaultLanguageHighlighterColors.METADATA);
    public static final TextAttributesKey TAG_ATTRIBUTE = createTextAttributesKey(
            "PICKLEFLOW_TAG_ATTRIBUTE", DefaultLanguageHighlighterColors.INSTANCE_FIELD);
    public static final TextAttributesKey STRING = createTextAttributesKey(
            "PICKLEFLOW_STRING", DefaultLanguageHighlighterColors.STRING);
    public static final TextAttributesKey NUMBER = createTextAttributesKey(
            "PICKLEFLOW_NUMBER", DefaultLanguageHighlighterColors.NUMBER);
    public static final TextAttributesKey WORD = createTextAttributesKey(
            "PICKLEFLOW_WORD", DefaultLanguageHighlighterColors.CONSTANT);
    public static final TextAttributesKey COMMENT = createTextAttributesKey(
            "PICKLEFLOW_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT);
    public static final TextAttributesKey DIRECTIVE = createTextAttributesKey(
            "PICKLEFLOW_DIRECTIVE", DefaultLanguageHighlighterColors.DOC_COMMENT_TAG);
    public static final TextAttributesKey PUNCTUATION = createTextAttributesKey(
            "PICKLEFLOW_PUNCTUATION", DefaultLanguageHighlighterColors.OPERATION_SIGN);
    public static final TextAttributesKey CELL = createTextAttributesKey(
            "PICKLEFLOW_CELL", DefaultLanguageHighlighterColors.STRING);
    public static final TextAttributesKey DOCSTRING_FENCE = createTextAttributesKey(
            "PICKLEFLOW_DOCSTRING_FENCE", DefaultLanguageHighlighterColors.BRACES);
    public static final TextAttributesKey DOCSTRING_CONTENT_TYPE = createTextAttributesKey(
            "PICKLEFLOW_DOCSTRING_CONTENT_TYPE", DefaultLanguageHighlighterColors.CLASS_REFERENCE);
    public static final TextAttributesKey DOCSTRING_TEXT = createTextAttributesKey(
            "PICKLEFLOW_DOCSTRING_TEXT", DefaultLanguageHighlighterColors.STRING);
    public static final TextAttributesKey OUTLINE_PARAMETER = createTextAttributesKey(
            "PICKLEFLOW_OUTLINE_PARAMETER", DefaultLanguageHighlighterColors.PARAMETER);
    public static final TextAttributesKey EXPRESSION = createTextAttributesKey(
            "PICKLEFLOW_EXPRESSION", DefaultLanguageHighlighterColors.VALID_STRING_ESCAPE);
    /** Inherits the expression's look, as both splice a value into the text. */
    public static final TextAttributesKey PLACEHOLDER = createTextAttributesKey(
            "PICKLEFLOW_PLACEHOLDER", EXPRESSION);
    public static final TextAttributesKey STEP_ARGUMENT = createTextAttributesKey(
            "PICKLEFLOW_STEP_ARGUMENT", DefaultLanguageHighlighterColors.NUMBER);

    private static final Map<IElementType, TextAttributesKey[]> LEXER_KEYS = new HashMap<>();

    static {
        for (TokenKind kind : TokenKind.values()) {
            TextAttributesKey key = lexerKeyFor(kind);
            if (key != null) {
                LEXER_KEYS.put(ExtendedGherkinTokenTypes.tokenType(kind), new TextAttributesKey[]{key});
            }
        }
        // an Examples header's cells, which the parser gives their own type, look as the lexer's cells do
        LEXER_KEYS.put(ExtendedGherkinTokenTypes.COLUMN, new TextAttributesKey[]{CELL});
    }

    @Override
    public @NotNull Lexer getHighlightingLexer() {
        return new ExtendedGherkinLexerAdapter(dialects);
    }

    @Override
    public TextAttributesKey @NotNull [] getTokenHighlights(IElementType tokenType) {
        return LEXER_KEYS.getOrDefault(tokenType, TextAttributesKey.EMPTY_ARRAY);
    }

    public static @Nullable TextAttributesKey overlayKeyFor(@NotNull Highlights.Kind kind) {
        return switch (kind) {
            case OUTLINE_PARAMETER -> OUTLINE_PARAMETER;
            case PLACEHOLDER -> PLACEHOLDER;
            case EXPRESSION -> EXPRESSION;
            case STEP_ARGUMENT -> STEP_ARGUMENT;
            case TAG_ATTRIBUTE -> TAG_ATTRIBUTE;
            case DESCRIPTION -> DESCRIPTION;
            case DIRECTIVE -> DIRECTIVE;
            case NAME -> NAME;
            default -> null;
        };
    }

    private static @Nullable TextAttributesKey lexerKeyFor(TokenKind kind) {
        if (kind.isHeaderKeyword() || kind.isStepKeyword()) {
            return KEYWORD;
        }
        return switch (kind) {
            case NAME -> NAME;
            case TEXT -> DESCRIPTION;
            case COMMENT -> COMMENT;
            case DIRECTIVE -> DIRECTIVE;
            case COLON, PIPE, LPAREN, RPAREN, LBRACKET, RBRACKET, LBRACE, RBRACE, COMMA, EQUALS -> PUNCTUATION;
            case TAG -> TAG;
            case STRING -> STRING;
            case NUMBER -> NUMBER;
            case WORD -> WORD;
            case CELL -> CELL;
            case DOCSTRING_FENCE -> DOCSTRING_FENCE;
            case DOCSTRING_CONTENT_TYPE -> DOCSTRING_CONTENT_TYPE;
            case DOCSTRING_TEXT -> DOCSTRING_TEXT;
            // Leave plain STEP_TEXT, WHITESPACE, and NEWLINE in default foreground so arguments & keywords stand out.
            default -> null;
        };
    }
}
