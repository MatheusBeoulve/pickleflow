package io.github.pickleflow.editor.intellij.gherkin.inspection;

import io.github.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports a step matching more than one definition, or whose table or DocString disagrees with its definition.
 */
public final class StepDefinitionMismatchInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.STEP_AMBIGUOUS, Problem.STEP_ARGUMENT_MISMATCH, Problem.STEP_FILTERED_OUT);
    }
}
