package io.github.pickleflow.gherkin.syntax;

/**
 * A token or a node of a {@link SyntaxTree}, spanning a range of the text.
 *
 * @since 0.1.0
 */
public sealed interface SyntaxElement permits SyntaxNode, SyntaxToken {

    /**
     * @return the offset of its first character in the text
     */
    int offset();

    /**
     * @return the offset just after its last character
     */
    int end();

    /**
     * @return the text it spans
     */
    String text();
}
