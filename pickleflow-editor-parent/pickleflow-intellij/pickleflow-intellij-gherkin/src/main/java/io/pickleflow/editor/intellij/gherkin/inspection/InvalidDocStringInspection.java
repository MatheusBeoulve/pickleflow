package io.pickleflow.editor.intellij.gherkin.inspection;

import io.pickleflow.gherkin.syntax.Problem;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * Reports DocString content its language cannot read, and a content type only glue the feature cannot use converts.
 */
public final class InvalidDocStringInspection extends FeatureProblemInspection {

    @Override
    public @NotNull Set<Problem> problems() {
        return Set.of(Problem.DOCSTRING_INVALID);
    }

    @Override
    protected boolean reportsUnreachableContentTypes() {
        return true;
    }
}
