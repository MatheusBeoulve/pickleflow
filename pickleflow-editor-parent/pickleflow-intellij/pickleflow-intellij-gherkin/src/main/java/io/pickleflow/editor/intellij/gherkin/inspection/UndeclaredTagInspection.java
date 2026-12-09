package io.pickleflow.editor.intellij.gherkin.inspection;

import io.pickleflow.gherkin.syntax.Problem;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * Reports a tag no {@code @Meta} type declares, when the project's tags are strict; how strict, and so how severe,
 * is the project's Extended Gherkin setting.
 */
public final class UndeclaredTagInspection extends FeatureProblemInspection {

    @Override
    public @NotNull Set<Problem> problems() {
        return Set.of(Problem.META_TAG_UNKNOWN);
    }
}
