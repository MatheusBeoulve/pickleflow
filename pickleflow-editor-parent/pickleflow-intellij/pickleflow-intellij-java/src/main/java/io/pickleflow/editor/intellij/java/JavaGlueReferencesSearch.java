package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.QueryExecutorBase;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.util.Processor;
import org.jetbrains.annotations.NotNull;

/**
 * Includes matching Extended Gherkin steps and tags when running Find Usages on Java step methods and {@code @Meta}
 * tag annotation types.
 */
public final class JavaGlueReferencesSearch
        extends QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters> {

    public JavaGlueReferencesSearch() {
        super(true);
    }

    @Override
    public void processQuery(@NotNull ReferencesSearch.SearchParameters parameters,
                             @NotNull Processor<? super PsiReference> consumer) {
        if (!(parameters.getEffectiveSearchScope() instanceof GlobalSearchScope scope)) {
            return;
        }
        PsiElement target = parameters.getElementToSearch();
        if (target instanceof PsiMethod method) {
            for (PsiReference ref : JavaGlueUsages.findStepReferences(method, scope)) {
                if (!consumer.process(ref)) {
                    return;
                }
            }
        } else if (target instanceof PsiClass psiClass && JavaGlueImplicitUsageProvider.isMetaAnnotation(psiClass)) {
            for (PsiReference ref : JavaGlueUsages.findTagReferences(psiClass, scope)) {
                if (!consumer.process(ref)) {
                    return;
                }
            }
        }
    }
}
