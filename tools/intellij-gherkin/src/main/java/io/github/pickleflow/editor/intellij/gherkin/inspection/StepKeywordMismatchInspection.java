package io.github.pickleflow.editor.intellij.gherkin.inspection;

import io.github.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports a step matching a definition only under another keyword, such as a {@code When} step matching a
 * {@code @Given} definition: it runs with that definition.
 */
public final class StepKeywordMismatchInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.STEP_KEYWORD_MISMATCH);
    }
}
