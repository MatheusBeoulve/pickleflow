package io.github.pickleflow.editor.intellij.gherkin.inspection;

import io.github.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports a step no definition the feature can use matches, or matches with all its values.
 */
public final class UndefinedStepInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.STEP_UNIMPLEMENTED, Problem.STEP_ARGUMENT_INVALID);
    }
}
