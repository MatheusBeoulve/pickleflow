package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.Nls;

/**
 * Reports a hook that wraps no feature, rule or scenario of the project's feature files, such as one whose
 * {@code @Where} selects nothing: it never runs. A hook of a scope no feature node opens, such as the run's, is not
 * checked.
 */
public final class UnusedHookInspection extends UnusedGlueInspection {

    @Override
    protected boolean checks(PsiMethod method) {
        return JavaGlueDeclarations.isHook(method) && JavaPsiHookReader.wrapsFeatureNodes(method);
    }

    @Override
    protected boolean used(PsiMethod method, GlobalSearchScope scope) {
        // the processor stops at the first node, so false means there is one
        return !JavaGlueUsages.processWrapped(method, scope, node -> false);
    }

    @Override
    protected @Nls String problem() {
        return PickleFlowJavaBundle.message("inspection.unused.hook.problem");
    }
}
