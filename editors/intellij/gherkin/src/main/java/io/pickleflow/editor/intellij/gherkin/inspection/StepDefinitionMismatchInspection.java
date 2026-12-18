package io.pickleflow.editor.intellij.gherkin.inspection;

import io.pickleflow.gherkin.syntax.Problem;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * Reports a step matching more than one definition, or whose table or DocString disagrees with its definition.
 */
public final class StepDefinitionMismatchInspection extends FeatureProblemInspection {

    @Override
    public @NotNull Set<Problem> problems() {
        return Set.of(Problem.STEP_AMBIGUOUS, Problem.STEP_ARGUMENT_MISMATCH, Problem.STEP_FILTERED_OUT);
    }
}
