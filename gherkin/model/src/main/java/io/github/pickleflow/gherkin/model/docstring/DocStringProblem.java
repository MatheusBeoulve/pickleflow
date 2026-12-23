package io.github.pickleflow.gherkin.model.docstring;

/**
 * A problem a {@code DocStringLanguage} finds in DocString content.
 *
 * @param line    the 1-based line of the content it is on, or {@code 0} if it concerns the content as a whole
 * @param message a description of the problem
 * @since 0.1.0
 */
public record DocStringProblem(int line, String message) {}
