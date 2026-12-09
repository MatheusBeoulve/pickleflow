package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.ImplicitUsageProvider;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.NotNull;

/**
 * Suppresses unused-symbol warnings for PickleFlow glue classes, step/hook/converter methods, and {@code @Meta}
 * tag annotations and attributes: the runtime and feature files use them, not Java code.
 */
public final class JavaGlueImplicitUsageProvider implements ImplicitUsageProvider {

    @Override
    public boolean isImplicitUsage(@NotNull PsiElement element) {
        if (element instanceof PsiMethod method) {
            return JavaGlueDeclarations.isGlueMethod(method) || JavaGlueDeclarations.isMetaAttribute(method);
        }
        return element instanceof PsiClass psiClass && JavaGlueDeclarations.isGlueClass(psiClass);
    }

    @Override
    public boolean isImplicitRead(@NotNull PsiElement element) {
        return false;
    }

    @Override
    public boolean isImplicitWrite(@NotNull PsiElement element) {
        return false;
    }
}
