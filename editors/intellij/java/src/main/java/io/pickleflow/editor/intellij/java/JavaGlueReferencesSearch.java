package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.application.QueryExecutorBase;
import com.intellij.openapi.application.ReadAction;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.SearchScope;
import com.intellij.psi.search.searches.MethodReferencesSearch;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.util.Processor;
import org.jetbrains.annotations.NotNull;

/**
 * Adds the feature files' references to searches for references of glue (see
 * {@link JavaGlueDeclarations#isReferencedByFeatures}). Rename and safe delete search with {@link ReferencesSearch};
 * Find Usages of a method searches with {@link MethodReferencesSearch}, which finds only text containing the method's
 * name, so {@link Methods} adds them there too. Both queries drop a reference found twice.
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
        process(parameters.getElementToSearch(), parameters.getEffectiveSearchScope(), consumer);
    }

    /** Adds the feature files' references to searches for references of a glue method, as Find Usages makes. */
    public static final class Methods
            extends QueryExecutorBase<PsiReference, MethodReferencesSearch.SearchParameters> {

        public Methods() {
            super(false);
        }

        @Override
        public void processQuery(@NotNull MethodReferencesSearch.SearchParameters parameters,
                                 @NotNull Processor<? super PsiReference> consumer) {
            process(parameters.getMethod(), ReadAction.compute(parameters::getEffectiveSearchScope), consumer);
        }
    }

    private static void process(PsiElement target, SearchScope searchScope, Processor<? super PsiReference> consumer) {
        if (!(searchScope instanceof GlobalSearchScope scope)
                || !ReadAction.compute(() -> target.isValid() && JavaGlueDeclarations.isReferencedByFeatures(target))) {
            return;
        }
        JavaGlueUsages.process(target, scope, consumer);
    }
}
