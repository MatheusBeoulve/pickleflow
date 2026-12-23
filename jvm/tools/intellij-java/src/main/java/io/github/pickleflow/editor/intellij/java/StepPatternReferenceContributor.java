package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiReferenceBase;
import com.intellij.psi.PsiReferenceContributor;
import com.intellij.psi.PsiReferenceRegistrar;
import com.intellij.psi.UastInjectionHostReferenceProvider;
import com.intellij.psi.UastReferenceRegistrar;
import com.intellij.patterns.uast.UastPatterns;
import com.intellij.util.ProcessingContext;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import org.jetbrains.uast.UExpression;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Registers soft references on placeholders (such as {@code {shopname}}) inside step pattern annotations
 * ({@code @Step}, {@code @Given}, {@code @When}, {@code @Then}, etc.) of any JVM language UAST reads (Java, Kotlin,
 * Groovy), leading to the {@code @ParameterType} method declaring each placeholder.
 */
public final class StepPatternReferenceContributor extends PsiReferenceContributor {

    @Override
    public void registerReferenceProviders(PsiReferenceRegistrar registrar) {
        UastReferenceRegistrar.registerUastReferenceProvider(registrar, UastPatterns.injectionHostUExpression(true),
                new StepPatternReferenceProvider(), PsiReferenceRegistrar.DEFAULT_PRIORITY);
    }

    private static final class StepPatternReferenceProvider extends UastInjectionHostReferenceProvider {

        @Override
        public PsiReference[] getReferencesForInjectionHost(UExpression expression, PsiLanguageInjectionHost host,
                                                            ProcessingContext context) {
            AnnotationStrings.Literal literal = AnnotationStrings.literal(host);
            AnnotationStrings.StepPatternTarget target =
                    literal != null ? AnnotationStrings.resolveStepPattern(literal) : null;
            if (literal == null || target == null || target.patternKind() != StepType.PatternKind.EXPRESSION) {
                return PsiReference.EMPTY_ARRAY;
            }
            List<PsiReference> refs = new ArrayList<>();
            for (StepExpressionAnalysis.Highlight h : StepExpressionAnalysis.highlights(
                    target.pattern(), target.patternKind(), target.readWith())) {
                String placeholder = target.pattern().substring(h.offset(), h.end());
                if (target.findMethod(placeholder) == null) {
                    continue;
                }
                TextRange range = literal.sourceRange(h.offset(), h.end());
                if (range != null) {
                    refs.add(new ParameterTypeReference(host, range, placeholder));
                }
            }
            return refs.isEmpty() ? PsiReference.EMPTY_ARRAY : refs.toArray(PsiReference.EMPTY_ARRAY);
        }
    }

    /**
     * A placeholder in a step annotation pattern leading to its declaring {@code @ParameterType} method. Renaming the
     * method leaves the placeholder text as it is.
     */
    private static final class ParameterTypeReference extends PsiReferenceBase<PsiElement> {

        private final String placeholder;

        private ParameterTypeReference(PsiElement element,
                                       TextRange rangeInElement,
                                       String placeholder) {
            super(element, rangeInElement, true);
            this.placeholder = placeholder;
        }

        @Override
        public @Nullable PsiElement resolve() {
            AnnotationStrings.Literal literal = AnnotationStrings.literal(myElement);
            AnnotationStrings.StepPatternTarget target =
                    literal != null ? AnnotationStrings.resolveStepPattern(literal) : null;
            PsiMethod method = target != null ? target.findMethod(placeholder) : null;
            return method != null && method.isValid() ? method : null;
        }

        @Override
        public PsiElement handleElementRename(String newElementName) {
            return myElement;
        }

        @Override
        public PsiElement bindToElement(PsiElement element) {
            return myElement;
        }
    }
}
