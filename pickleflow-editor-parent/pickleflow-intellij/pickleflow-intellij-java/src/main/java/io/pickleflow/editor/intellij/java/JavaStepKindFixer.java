package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import io.pickleflow.editor.intellij.gherkin.api.GherkinStepKindFixer;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.glue.annotation.api.When;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Widens a step definition for one keyword to steps under any keyword: {@code @Given}, {@code @When} or {@code @Then}
 * becomes {@code @Step}, and {@code @Step(kind = ...)} loses its {@code kind}. A step bound by an annotation of the
 * user's own, composed with {@code @Step}, gets no fix, as changing it would change every step it binds.
 */
public final class JavaStepKindFixer implements GherkinStepKindFixer {

    private static final Map<String, StepType.Kind> KIND_ANNOTATIONS = Map.of(
            Given.class.getName(), StepType.Kind.GIVEN,
            When.class.getName(), StepType.Kind.WHEN,
            Then.class.getName(), StepType.Kind.THEN);

    @Override
    public @NotNull List<IntentionAction> anyKeyword(@NotNull PsiElement definition, @NotNull StepType stepType) {
        if (!(definition instanceof PsiMethod method) || stepType.kind() == StepType.Kind.ANY) {
            return List.of();
        }
        PsiConstantEvaluationHelper eval = JavaPsiFacade.getInstance(method.getProject()).getConstantEvaluationHelper();
        List<IntentionAction> fixes = new ArrayList<>();
        for (PsiAnnotation annotation : method.getAnnotations()) {
            String name = annotation.getQualifiedName();
            if (name == null) {
                continue;
            }
            if (KIND_ANNOTATIONS.get(name) == stepType.kind() && binds(annotation, stepType, eval)) {
                fixes.add(JavaStepAnyKeywordFix.replaceWithStep(annotation));
            } else if (name.equals(JavaPsiStepReader.STEP)) {
                addRemoveKind(annotation, stepType, eval, fixes);
            } else if (name.equals(JavaPsiStepReader.STEP_LIST)) {
                PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue("value");
                if (value == null) {
                    continue;
                }
                PsiAnnotationMemberValue[] items = value instanceof PsiArrayInitializerMemberValue array
                        ? array.getInitializers() : new PsiAnnotationMemberValue[] {value};
                for (PsiAnnotationMemberValue item : items) {
                    if (item instanceof PsiAnnotation nested) {
                        addRemoveKind(nested, stepType, eval, fixes);
                    }
                }
            }
        }
        return List.copyOf(fixes);
    }

    private static void addRemoveKind(PsiAnnotation step, StepType stepType, PsiConstantEvaluationHelper eval,
                                      List<IntentionAction> fixes) {
        Object kind = JavaPsiAnnotationHelper.evaluate(step.findDeclaredAttributeValue("kind"), eval);
        if (stepType.kind().name().equals(kind) && binds(step, stepType, eval)) {
            fixes.add(JavaStepAnyKeywordFix.removeKind(step, stepType.kind()));
        }
    }

    /** Whether {@code annotation} binds {@code stepType}'s pattern. */
    private static boolean binds(PsiAnnotation annotation, StepType stepType, PsiConstantEvaluationHelper eval) {
        @Nullable Object pattern = JavaPsiAnnotationHelper.evaluate(annotation.findDeclaredAttributeValue("value"), eval);
        return pattern instanceof String text && text.strip().equals(stepType.pattern());
    }
}
