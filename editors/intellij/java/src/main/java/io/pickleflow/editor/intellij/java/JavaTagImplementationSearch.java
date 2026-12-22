package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.QueryExecutorBase;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.search.searches.DefinitionsScopedSearch;
import com.intellij.util.Processor;
import org.jetbrains.annotations.NotNull;

/**
 * Adds, to the implementations of a {@code @Meta} tag type, what a run does with the tag: the policy its
 * {@code @PolicyBy} names, which wraps the scenarios carrying the tag, then the configurers its {@code @ConfiguredBy}
 * bindings name, which configure the nodes carrying it. Go to Implementation on the type, or on a tag in a feature,
 * which refers to it, leads there.
 */
public final class JavaTagImplementationSearch
        extends QueryExecutorBase<PsiElement, DefinitionsScopedSearch.SearchParameters> {

    /** {@code io.pickleflow.processor.api.PolicyBy}, named as the plugin does not depend on its module. */
    static final String POLICY_BY = "io.pickleflow.processor.api.PolicyBy";

    public JavaTagImplementationSearch() {
        super(true);
    }

    @Override
    public void processQuery(@NotNull DefinitionsScopedSearch.SearchParameters parameters,
                             @NotNull Processor<? super PsiElement> consumer) {
        if (!(parameters.getElement() instanceof PsiClass tagType) || !JavaGlueDeclarations.isMetaAnnotation(tagType)) {
            return;
        }
        PsiAnnotation policyBy = tagType.getAnnotation(POLICY_BY);
        PsiAnnotationMemberValue value = policyBy != null ? policyBy.findAttributeValue("value") : null;
        if (value instanceof PsiClassObjectAccessExpression classLiteral
                && classLiteral.getOperand().getType() instanceof PsiClassType policyType) {
            PsiClass policy = policyType.resolve();
            if (policy != null && !consumer.process(policy)) {
                return;
            }
        }
        for (PsiClass configurer : JavaPsiConfigurerReader.configurerClasses(tagType)) {
            if (!consumer.process(configurer)) {
                return;
            }
        }
    }
}
