package io.github.pickleflow.gherkin.api.docstring;

import io.github.pickleflow.gherkin.model.docstring.DocStringProblem;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Contract for a language DocString content can be written in ({@code ```json}): validates content and optionally
 * formats it when a feature is written.
 *
 * @since 0.1.0
 */
public interface DocStringLanguage {

    /**
     * @return content types this language handles (such as {@code json} and {@code application/json}), matched
     *         ignoring case and surrounding whitespace
     */
    Set<String> contentTypes();

    /**
     * Validates the raw DocString {@code content}.
     *
     * @param content DocString body
     * @return problems found, or an empty list when valid
     */
    List<DocStringProblem> validate(String content);

    /**
     * Formats and indents {@code content} by {@code indent} spaces, or returns empty to preserve original formatting.
     *
     * @param content DocString body
     * @param indent  spaces each output line must begin with
     * @return formatted content, or empty
     */
    Optional<String> format(String content, int indent);

    /**
     * Precedence when multiple languages claim the same content type (higher wins).
     *
     * @return priority value
     */
    int priority();
}
