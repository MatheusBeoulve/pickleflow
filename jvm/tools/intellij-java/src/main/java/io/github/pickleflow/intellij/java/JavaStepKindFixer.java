package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiElement;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.intellij.gherkin.api.GherkinStepKindFixer;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UMethod;
import org.jetbrains.uast.UastContextKt;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Widens a step definition for one keyword to steps under any keyword: {@code @Given}, {@code @When} or {@code @Then}
 * becomes {@code @Step}, and {@code @Step(kind = ...)} loses its {@code kind}. A step bound by an annotation of the
 * user's own, composed with {@code @Step}, gets no fix, as changing it would change every step it binds. Java,
 * Kotlin and Groovy definitions get it alike.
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
        if (method == null || source == null || GlueSourceText.Language.of(source.getContainingFile()) == null) {
            return List.of();
        }
        List<IntentionAction> fixes = new ArrayList<>();
        for (UAnnotation annotation : method.getUAnnotations()) {
            String name = annotation.getQualifiedName();
            if (name == null) {
                continue;
            }
            if (KIND_ANNOTATIONS.get(name) == stepType.kind() && binds(annotation, stepType)) {
                addIfPresent(fixes, JavaStepAnyKeywordFix.replaceWithStep(annotation));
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
        // read as the glue rules read it, which Groovy's UAST value alone does not give
        PsiAnnotation written = step.getJavaPsi();
        Object kind = written != null
                ? UastAnnotationReader.explicitValues(written,
                        JavaPsiFacade.getInstance(written.getProject()).getConstantEvaluationHelper(), null).get("kind")
                : null;
        if (stepType.kind().name().equals(kind) && binds(step, stepType)) {
            addIfPresent(fixes, JavaStepAnyKeywordFix.removeKind(step, stepType.kind()));
        }
    }

    private static void addIfPresent(List<IntentionAction> fixes, @Nullable IntentionAction fix) {
        if (fix != null) {
            fixes.add(fix);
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
