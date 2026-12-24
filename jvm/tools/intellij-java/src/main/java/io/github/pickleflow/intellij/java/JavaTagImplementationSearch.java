package io.github.pickleflow.intellij.java;

import com.intellij.openapi.application.QueryExecutorBase;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.search.searches.DefinitionsScopedSearch;
import com.intellij.util.Processor;

/**
 * Adds, to the implementations of a {@code @Meta} tag type, what a run does with the tag: the policy its
 * {@code @PolicyBy} names, which wraps the scenarios carrying the tag, then the configurers its {@code @ConfiguredBy}
 * bindings name, which configure the nodes carrying it. Go to Implementation on the type, or on a tag in a feature,
 * which refers to it, leads there.
 */
public final class JavaTagImplementationSearch
        extends QueryExecutorBase<PsiElement, DefinitionsScopedSearch.SearchParameters> {

    /** {@code io.github.pickleflow.glue.annotation.api.PolicyBy}, named as the plugin does not depend on its module. */
    static final String POLICY_BY = "io.github.pickleflow.glue.annotation.api.PolicyBy";

    public JavaTagImplementationSearch() {
        super(true);
    }

    @Override
    public void processQuery(DefinitionsScopedSearch.SearchParameters parameters,
                             Processor<? super PsiElement> consumer) {
        PsiElement element = parameters.getElement();
        PsiClass tagType = element instanceof PsiClass psiClass ? psiClass
                : UastGlueDeclarations.declaredBy(element) instanceof PsiClass uastClass ? uastClass : null;
        if (tagType == null || !JavaGlueDeclarations.isMetaAnnotation(tagType)) {
            return;
        }
        PsiAnnotation policyBy = tagType.getAnnotation(POLICY_BY);
        PsiClass policy = policyBy != null ? UastAnnotationReader.classLiteral(policyBy, "value") : null;
        if (policy != null && !consumer.process(policy)) {
            return;
        }
        for (PsiClass configurer : JavaPsiConfigurerReader.configurerClasses(tagType)) {
            if (!consumer.process(configurer)) {
                return;
            }
        }
    }
}
