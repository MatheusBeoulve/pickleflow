package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiJavaFile;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinStepKindFixer;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UExpression;
import org.jetbrains.uast.UMethod;
import org.jetbrains.uast.UastContextKt;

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
    public List<IntentionAction> anyKeyword(PsiElement definition, StepType stepType) {
        if (stepType.kind() == StepType.Kind.ANY) {
            return List.of();
        }
        UMethod method = UastContextKt.toUElement(definition, UMethod.class);
        PsiElement source = method != null ? method.getSourcePsi() : null;
        if (method == null || source == null || !(source.getContainingFile() instanceof PsiJavaFile)) {
            return List.of();
        }
        List<IntentionAction> fixes = new ArrayList<>();
        for (UAnnotation annotation : method.getUAnnotations()) {
            String name = annotation.getQualifiedName();
            if (name == null) {
                continue;
            }
            PsiAnnotation psiAnnotation = annotation.getJavaPsi();
            if (KIND_ANNOTATIONS.get(name) == stepType.kind() && binds(annotation, stepType)
                    && psiAnnotation != null) {
                fixes.add(JavaStepAnyKeywordFix.replaceWithStep(psiAnnotation));
            } else if (name.equals(JavaPsiStepReader.STEP)) {
                addRemoveKind(annotation, stepType, fixes);
            } else if (name.equals(JavaPsiStepReader.STEP_LIST)) {
                for (UAnnotation nested : UastAnnotationReader.repeated(annotation, "value")) {
                    addRemoveKind(nested, stepType, fixes);
                }
            }
        }
        return List.copyOf(fixes);
    }

    private static void addRemoveKind(UAnnotation step, StepType stepType, List<IntentionAction> fixes) {
        UExpression kindExpr = step.findDeclaredAttributeValue("kind");
        Object kind = kindExpr != null ? UastAnnotationReader.evaluate(kindExpr) : null;
        PsiAnnotation psiAnnotation = step.getJavaPsi();
        if (stepType.kind().name().equals(kind) && binds(step, stepType) && psiAnnotation != null) {
            fixes.add(JavaStepAnyKeywordFix.removeKind(psiAnnotation, stepType.kind()));
        }
    }

    /** Whether {@code annotation} binds {@code stepType}'s pattern. */
    private static boolean binds(UAnnotation annotation, StepType stepType) {
        for (UastAnnotationReader.StringLiteral literal : UastAnnotationReader.strings(annotation, "value")) {
            if (literal.value().strip().equals(stepType.pattern())) {
                return true;
            }
        }
        return false;
    }
}
