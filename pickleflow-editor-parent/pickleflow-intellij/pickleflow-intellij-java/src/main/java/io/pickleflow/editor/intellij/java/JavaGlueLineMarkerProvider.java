package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder;
import com.intellij.icons.AllIcons;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.List;

/**
 * Adds gutter navigation icons on Java step definitions and {@code @Meta} annotation types pointing to every
 * matching {@code .feature} step or tag in the project.
 */
public final class JavaGlueLineMarkerProvider extends RelatedItemLineMarkerProvider {

    @Override
    protected void collectNavigationMarkers(@NotNull PsiElement element,
                                            @NotNull Collection<? super RelatedItemLineMarkerInfo<?>> result) {
        if (!(element instanceof PsiIdentifier identifier)) {
            return;
        }
        PsiElement parent = identifier.getParent();
        GlobalSearchScope scope = GlobalSearchScope.projectScope(identifier.getProject());
        if (parent instanceof PsiMethod method && hasStepAnnotation(method)) {
            List<PsiElement> targets = JavaGlueUsages.findStepTargets(method, scope);
            if (!targets.isEmpty()) {
                result.add(NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementedMethod)
                        .setTargets(targets)
                        .setTooltipText("Navigate to matching Gherkin step(s)")
                        .createLineMarkerInfo(identifier));
            }
        } else if (parent instanceof PsiClass psiClass && JavaGlueImplicitUsageProvider.isMetaAnnotation(psiClass)) {
            List<PsiElement> targets = JavaGlueUsages.findTagTargets(psiClass, scope);
            if (!targets.isEmpty()) {
                result.add(NavigationGutterIconBuilder.create(AllIcons.Gutter.ImplementedMethod)
                        .setTargets(targets)
                        .setTooltipText("Navigate to matching Gherkin tag(s)")
                        .createLineMarkerInfo(identifier));
            }
        }
    }

    private static boolean hasStepAnnotation(PsiMethod method) {
        for (PsiAnnotation annotation : method.getAnnotations()) {
            PsiClass annClass = annotation.resolveAnnotationType();
            if (annClass != null && JavaGlueImplicitUsageProvider.isStepAnnotation(annClass)) {
                return true;
            }
        }
        return false;
    }
}
