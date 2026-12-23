package io.github.pickleflow.editor.intellij.gherkin.inspection;

import io.github.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports an outline parameter, such as {@code <count>}, naming no column of the outline's Examples.
 */
public final class UnknownOutlineParameterInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.OUTLINE_UNKNOWN_PARAMETER);
    }
}
