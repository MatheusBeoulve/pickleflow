package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder;
import com.intellij.icons.AllIcons;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReference;
import com.intellij.psi.search.GlobalSearchScope;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

import javax.swing.Icon;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Marks, in the gutter, a step definition with the feature steps it matches and a {@code @Meta} type with the tags
 * naming it, each navigating to them. A declaration nothing in a feature uses gets no mark.
 *
 * <p>It runs in the slow line-marker pass, and only for glue declarations; which feature uses what comes from
 * {@link GherkinFeatureUsages}, which keeps it per feature file.</p>
 */
public final class JavaGlueLineMarkerProvider extends RelatedItemLineMarkerProvider {

    private static final Icon ICON = AllIcons.Gutter.ImplementedMethod;

    @Override
    public @NotNull Icon getIcon() {
        return ICON;
    }

    @Override
    public @NotNull String getName() {
        return PickleFlowJavaBundle.message("gutter.name");
    }

    @Override
    protected void collectNavigationMarkers(@NotNull PsiElement element,
                                            @NotNull Collection<? super RelatedItemLineMarkerInfo<?>> result) {
        if (!(element instanceof PsiIdentifier identifier)) {
            return;
        }
        PsiElement parent = identifier.getParent();
        if (parent instanceof PsiMethod method && identifier.equals(method.getNameIdentifier())
                && JavaGlueDeclarations.isStepDefinition(method)) {
            mark(identifier, method, PickleFlowJavaBundle.message("gutter.steps.tooltip"), result);
        } else if (parent instanceof PsiClass psiClass && identifier.equals(psiClass.getNameIdentifier())
                && JavaGlueDeclarations.isMetaAnnotation(psiClass)) {
            mark(identifier, psiClass, PickleFlowJavaBundle.message("gutter.tags.tooltip"), result);
        }
    }

    private static void mark(PsiIdentifier identifier,
                             PsiElement declaration,
                             @Nls String tooltip,
                             Collection<? super RelatedItemLineMarkerInfo<?>> result) {
        Set<PsiElement> usages = new LinkedHashSet<>();
        GlobalSearchScope scope = GlobalSearchScope.projectScope(identifier.getProject());
        identifier.getProject().getService(GherkinFeatureUsages.class).processReferences(declaration, scope,
                (PsiReference reference) -> {
                    usages.add(reference.getElement());
                    return true;
                });
        if (!usages.isEmpty()) {
            result.add(NavigationGutterIconBuilder.create(ICON)
                    .setTargets(usages)
                    .setTooltipText(tooltip)
                    .createLineMarkerInfo(identifier));
        }
    }
}
