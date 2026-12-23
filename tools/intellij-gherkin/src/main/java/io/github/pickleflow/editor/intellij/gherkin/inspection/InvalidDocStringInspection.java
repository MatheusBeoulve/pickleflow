package io.github.pickleflow.editor.intellij.gherkin.inspection;

import io.github.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports DocString content its language cannot read, and a content type only glue the feature cannot use converts.
 */
public final class InvalidDocStringInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.DOCSTRING_INVALID);
    }

    @Override
    protected boolean reportsUnreachableContentTypes() {
        return true;
    }
}
