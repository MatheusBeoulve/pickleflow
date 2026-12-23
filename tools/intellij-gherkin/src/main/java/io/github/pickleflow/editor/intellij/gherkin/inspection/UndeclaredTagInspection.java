package io.github.pickleflow.editor.intellij.gherkin.inspection;

import io.github.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports a tag no {@code @Meta} type declares, when the project's tags are strict; how strict, and so how severe,
 * is the project's Extended Gherkin setting.
 */
public final class UndeclaredTagInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.META_TAG_UNKNOWN);
    }
}
