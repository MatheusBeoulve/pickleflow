package io.github.pickleflow.editor.intellij.gherkin.inspection;

import io.github.pickleflow.gherkin.syntax.Problem;

import java.util.Set;

/**
 * Reports valid Gherkin that is probably not meant: a nameless or repeated feature, a scenario without steps, an outline
 * without Examples, Extended Gherkin tags without the {@code # extended: true} header, or no feature at all.
 */
public final class ProbableMistakeInspection extends FeatureProblemInspection {

    @Override
    public Set<Problem> problems() {
        return Set.of(Problem.EXTENDED_SYNTAX_WITHOUT_HEADER, Problem.NO_FEATURE, Problem.NAME_MISSING,
                Problem.FEATURE_NAME_REPEATED, Problem.SCENARIO_WITHOUT_STEPS, Problem.OUTLINE_WITHOUT_EXAMPLES);
    }
}
