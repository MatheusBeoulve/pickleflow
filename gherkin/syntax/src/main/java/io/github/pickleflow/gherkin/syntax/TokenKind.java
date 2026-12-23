package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.StepKeyword;
import org.jspecify.annotations.Nullable;

/**
 * What a {@link SyntaxToken} is. Every character of a text belongs to exactly one token, so the tokens of a text,
 * joined, are the text.
 *
 * @since 0.1.0
 */
public enum TokenKind {

    /** Spaces and tabs (and a byte order mark at the very start), never a line break. */
    WHITESPACE,
    /** One line break: {@code \n}, {@code \r\n} or {@code \r}. */
    NEWLINE,
    /** A comment, {@code #} to the end of the line, trailing whitespace excluded. */
    COMMENT,
    /** A comment that is a {@code # language: xx} or {@code # extended: true} directive. */
    DIRECTIVE,
    /** A line of free text: a description line, or a line that is nothing else. */
    TEXT,

    /** {@code Feature}, in the dialect in effect. */
    FEATURE_KEYWORD,
    /** {@code Rule}. */
    RULE_KEYWORD,
    /** {@code Background}. */
    BACKGROUND_KEYWORD,
    /** {@code Scenario} or {@code Example}. */
    SCENARIO_KEYWORD,
    /** {@code Scenario Outline} or {@code Scenario Template}. */
    SCENARIO_OUTLINE_KEYWORD,
    /** {@code Examples} or {@code Scenarios}. */
    EXAMPLES_KEYWORD,
    /** The {@code :} after a header keyword. */
    COLON,
    /** The name after a header keyword's colon. */
    NAME,

    /** {@code Given}. */
    GIVEN_KEYWORD,
    /** {@code When}. */
    WHEN_KEYWORD,
    /** {@code Then}. */
    THEN_KEYWORD,
    /** {@code And}. */
    AND_KEYWORD,
    /** {@code But}. */
    BUT_KEYWORD,
    /** {@code *} as a step keyword. */
    STAR_KEYWORD,
    /** The text of a step, after its keyword. */
    STEP_TEXT,

    /** A {@code |} of a table row. */
    PIPE,
    /** The text of a table cell, its escapes ({@code \|}, {@code \\}, {@code \n}) still written, whitespace around excluded. */
    CELL,

    /** A DocString's opening or closing {@code """} or {@code ```}. */
    DOCSTRING_FENCE,
    /** The content type after an opening DocString fence, such as {@code json}. */
    DOCSTRING_CONTENT_TYPE,
    /** A line inside a DocString, indentation included. */
    DOCSTRING_TEXT,

    /** A tag's {@code @} and name: {@code @Retry}; in standard Gherkin, a whole whitespace-separated tag. */
    TAG,
    /** {@code (} of a tag's arguments. */
    LPAREN,
    /** {@code )} of a tag's arguments. */
    RPAREN,
    /** {@code [} of a tag attribute list. */
    LBRACKET,
    /** {@code ]} of a tag attribute list. */
    RBRACKET,
    /** <code>{</code> of a tag attribute list of tags. */
    LBRACE,
    /** <code>}</code> of a tag attribute list of tags. */
    RBRACE,
    /** {@code ,} between tag attributes or list items. */
    COMMA,
    /** {@code =} between a tag attribute's name and value. */
    EQUALS,
    /** A quoted tag attribute value, quotes included; it may span lines, and lacks its closing quote when never closed. */
    STRING,
    /** A number as a tag attribute value, such as {@code 3}, {@code 5L} or {@code 2.50}. */
    NUMBER,
    /** Any other word on a tag line: an attribute name, {@code true}, {@code false}, an unquoted value such as
     * {@code TimeUnit.SECONDS}, or, among standard Gherkin tags, a word that is not a tag. */
    WORD;

    /**
     * @return whether the token is whitespace, a line break or a comment, which carry no Gherkin structure
     */
    public boolean isTrivia() {
        return this == WHITESPACE || this == NEWLINE || this == COMMENT || this == DIRECTIVE;
    }

    /**
     * @return whether the token is the keyword of a header: Feature, Rule, Background, Scenario, Scenario Outline or
     *         Examples
     */
    public boolean isHeaderKeyword() {
        return compareTo(FEATURE_KEYWORD) >= 0 && compareTo(EXAMPLES_KEYWORD) <= 0;
    }

    /**
     * @return whether the token is a step keyword, {@code *} included
     */
    public boolean isStepKeyword() {
        return compareTo(GIVEN_KEYWORD) >= 0 && compareTo(STAR_KEYWORD) <= 0;
    }

    /**
     * @return whether the token belongs to tag syntax: a tag, its arguments' punctuation, or a value
     */
    public boolean isTagSyntax() {
        return compareTo(TAG) >= 0;
    }

    /**
     * @return the step keyword this token is, or {@code null} if it is not a step keyword
     */
    public @Nullable StepKeyword stepKeyword() {
        return switch (this) {
            case GIVEN_KEYWORD -> StepKeyword.GIVEN;
            case WHEN_KEYWORD -> StepKeyword.WHEN;
            case THEN_KEYWORD -> StepKeyword.THEN;
            case AND_KEYWORD -> StepKeyword.AND;
            case BUT_KEYWORD -> StepKeyword.BUT;
            case STAR_KEYWORD -> StepKeyword.STAR;
            default -> null;
        };
    }

    static TokenKind keywordOf(StepKeyword keyword) {
        return switch (keyword) {
            case GIVEN -> GIVEN_KEYWORD;
            case WHEN -> WHEN_KEYWORD;
            case THEN -> THEN_KEYWORD;
            case AND -> AND_KEYWORD;
            case BUT -> BUT_KEYWORD;
            case STAR -> STAR_KEYWORD;
        };
    }
}
