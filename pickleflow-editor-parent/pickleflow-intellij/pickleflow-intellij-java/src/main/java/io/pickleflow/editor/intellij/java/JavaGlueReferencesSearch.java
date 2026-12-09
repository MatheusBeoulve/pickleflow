package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.QueryExecutorBase;
import com.intellij.openapi.application.ReadAction;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.util.Processor;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import org.jetbrains.annotations.NotNull;

/**
 * Adds the feature files' references to searches for references of glue: the steps a step definition matches, the
 * tags of a {@code @Meta} type, and the tags giving an attribute of one. Find Usages, rename and safe delete see them
 * through it.
 *
 * <p>Every other element is passed over at once, as most searches are for other code. The feature files are searched
 * one read action each, so a search does not keep the IDE from writing meanwhile.</p>
 */
public final class JavaGlueReferencesSearch
        extends QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters> {

    public JavaGlueReferencesSearch() {
        super(false);
    }

    @Override
    public void processQuery(@NotNull ReferencesSearch.SearchParameters parameters,
                             @NotNull Processor<? super PsiReference> consumer) {
        if (!(parameters.getEffectiveSearchScope() instanceof GlobalSearchScope scope)) {
            return;
        }
        PsiElement target = parameters.getElementToSearch();
        if (!ReadAction.compute(() -> target.isValid() && isGlue(target))) {
            return;
        }
        target.getProject().getService(GherkinFeatureUsages.class).processReferences(target, scope, consumer);
    }

    private static boolean isGlue(PsiElement target) {
        if (target instanceof PsiMethod method) {
            return JavaGlueDeclarations.isStepDefinition(method) || JavaGlueDeclarations.isMetaAttribute(method);
        }
        return target instanceof PsiClass psiClass && JavaGlueDeclarations.isMetaAnnotation(psiClass);
    }
}
