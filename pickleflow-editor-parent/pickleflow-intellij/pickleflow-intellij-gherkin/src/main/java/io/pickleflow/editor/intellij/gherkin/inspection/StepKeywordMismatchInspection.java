package io.pickleflow.editor.intellij.gherkin.inspection;

import io.pickleflow.gherkin.syntax.Problem;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * Reports a step matching a definition only under another keyword, such as a {@code When} step matching a
 * {@code @Given} definition: it runs with that definition.
 */
public final class StepKeywordMismatchInspection extends FeatureProblemInspection {

    @Override
    public @NotNull Set<Problem> problems() {
        return Set.of(Problem.STEP_KEYWORD_MISMATCH);
    }
}
