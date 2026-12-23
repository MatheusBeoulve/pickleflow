package io.github.pickleflow.gherkin.syntax;

/**
 * What a {@link SyntaxNode} is. Whitespace, line breaks and comments before an element belong to its parent, so a
 * node starts at its first significant token.
 *
 * @since 0.1.0
 */
public enum NodeKind {

    /** The whole text: features, and the comments and blank lines around them. */
    FILE,
    /** Tags, the {@code Feature:} header, a description, an optional background, scenarios and rules. */
    FEATURE,
    /** Tags, the {@code Rule:} header, a description, an optional background and scenarios. */
    RULE,
    /** The {@code Background:} header, a description and steps. */
    BACKGROUND,
    /** Tags, the {@code Scenario:} or {@code Scenario Outline:} header, a description, steps and examples. */
    SCENARIO,
    /** Tags, the {@code Examples:} header, a description and a table. */
    EXAMPLES,
    /** The free text lines after a header, with the blank lines and comments between them. */
    DESCRIPTION,
    /** A step keyword, its text and an optional DocString or table. */
    STEP,
    /** The rows of a step's or examples' table. */
    DATA_TABLE,
    /** One table row: pipes and cells. */
    ROW,
    /** A DocString: its fences, content type and lines. */
    DOC_STRING,
    /** Consecutive tag lines, an Extended Gherkin tag possibly spanning several. */
    TAGS,
    /** One tag: its {@code @name} token and optional arguments; also a nested tag used as a value. */
    TAG,
    /** A tag's parenthesized arguments: one value, or attributes. */
    ARGUMENTS,
    /** {@code name = value} in a tag's arguments. */
    ATTRIBUTE,
    /** {@code [values]} as a tag attribute value. */
    LIST,
    /** An implicit object {@code { ... }} as a tag attribute value. */
    OBJECT,
    /** Something out of place, kept whole; a {@link Diagnostic} says what is wrong. */
    ERROR
}
