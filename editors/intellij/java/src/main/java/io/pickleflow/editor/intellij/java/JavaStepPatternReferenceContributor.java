package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.util.TextRange;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.psi.PsiReferenceContributor;
import com.intellij.psi.PsiReferenceProvider;
import com.intellij.psi.PsiReferenceRegistrar;
import com.intellij.psi.PsiStatement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.ProcessingContext;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Registers soft references on placeholders (such as {@code {shopname}}) inside Java step pattern annotations
 * ({@code @Step}, {@code @Given}, {@code @When}, {@code @Then}, etc.) leading to the {@code @ParameterType} method
 * declaring each placeholder.
 */
public final class JavaStepPatternReferenceContributor extends PsiReferenceContributor {

    @Override
    public void registerReferenceProviders(@NotNull PsiReferenceRegistrar registrar) {
        registrar.registerReferenceProvider(
                PlatformPatterns.psiElement(PsiLiteralExpression.class),
                new StepPatternReferenceProvider());
    }

    private static final class StepPatternReferenceProvider extends PsiReferenceProvider {

        @Override
        public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                               @NotNull ProcessingContext context) {
            if (!(element instanceof PsiLiteralExpression literal) || literal.isTextBlock()
                    || !(literal.getValue() instanceof String)) {
                return PsiReference.EMPTY_ARRAY;
            }
            if (PsiTreeUtil.getParentOfType(literal, PsiAnnotation.class, true,
                    PsiCodeBlock.class, PsiStatement.class) == null) {
                return PsiReference.EMPTY_ARRAY;
            }
            JavaAnnotationStrings.StepPatternTarget target = JavaAnnotationStrings.resolveStepPattern(literal);
            if (target == null || target.patternKind() != StepType.PatternKind.EXPRESSION) {
                return PsiReference.EMPTY_ARRAY;
            }
            String literalText = literal.getText();
            List<PsiReference> refs = new ArrayList<>();
            for (StepExpressionAnalysis.Highlight h : StepExpressionAnalysis.highlights(
                    target.pattern(), target.patternKind(), target.readWith())) {
                String placeholder = target.pattern().substring(h.offset(), h.end());
                if (target.findMethod(placeholder) == null) {
                    continue;
                }
                TextRange range = JavaAnnotationStrings.mapRangeInLiteral(literalText, h.offset(), h.end());
                if (range != null) {
                    refs.add(new ParameterTypeReference(literal, range, placeholder));
                }
            }
            return refs.isEmpty() ? PsiReference.EMPTY_ARRAY : refs.toArray(PsiReference.EMPTY_ARRAY);
        }
    }

    /**
     * A placeholder in a step annotation pattern leading to its declaring {@code @ParameterType} method. Renaming the
     * method leaves the placeholder text as it is.
     */
    private static final class ParameterTypeReference extends PsiReferenceBase<PsiLiteralExpression> {

        private final String placeholder;

        private ParameterTypeReference(@NotNull PsiLiteralExpression element,
                                       @NotNull TextRange rangeInElement,
                                       @NotNull String placeholder) {
            super(element, rangeInElement, true);
            this.placeholder = placeholder;
        }

        @Override
        public @Nullable PsiElement resolve() {
            JavaAnnotationStrings.StepPatternTarget target = JavaAnnotationStrings.resolveStepPattern(myElement);
            PsiMethod method = target != null ? target.findMethod(placeholder) : null;
            return method != null && method.isValid() ? method : null;
        }

        @Override
        public PsiElement handleElementRename(@NotNull String newElementName) {
            return myElement;
        }

        @Override
        public PsiElement bindToElement(@NotNull PsiElement element) {
            return myElement;
        }
    }
}
