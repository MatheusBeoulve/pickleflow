package io.pickleflow.editor.intellij.gherkin.inspection;

import io.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports a step matching a deprecated definition, and a tag of a deprecated {@code @Meta} type.
 */
public final class DeprecatedUsageInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.STEP_DEPRECATED, Problem.META_TAG_DEPRECATED);
    }
}
