package io.github.pickleflow.editor.intellij.java;

import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.Step;
import org.jspecify.annotations.Nullable;

/**
 * The step annotation's names, and the pattern kind its attribute gives, for the Java editor's own features that read
 * an annotation as it is written (a pattern literal, a step keyword fix). What the glue is, and what reaches a
 * feature, is the shared glue rules' reading ({@link PsiModuleGlue}).
 */
final class JavaPsiStepReader {

    static final String STEP = Step.class.getName();
    static final String STEP_LIST = Step.List.class.getCanonicalName();

    private JavaPsiStepReader() {}

    static StepType.PatternKind parsePatternKind(@Nullable Object value) {
        if (value instanceof String s) {
            try {
                return StepType.PatternKind.valueOf(s);
            } catch (IllegalArgumentException ignored) {
                // fallback below
            }
        }
        return StepType.PatternKind.EXPRESSION;
    }
}
