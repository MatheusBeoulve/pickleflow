package io.github.pickleflow.editor.intellij.gherkin.inspection;

import io.github.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports a tag its {@code @Meta} type does not allow: an unknown or invalid attribute, a missing required one, a tag
 * where it cannot go, repeated, ambiguous, or missing where it is required.
 */
public final class InvalidTagInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.META_TAG_AMBIGUOUS, Problem.META_TAG_UNKNOWN_ATTRIBUTE, Problem.META_TAG_NOT_ALLOWED_HERE,
                Problem.META_TAG_REPEATED, Problem.META_TAG_INVALID, Problem.META_TAG_ATTRIBUTE_MISSING,
                Problem.META_TAG_ATTRIBUTE_INVALID, Problem.META_TAG_MISSING);
    }
}
