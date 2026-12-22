package io.pickleflow.editor.intellij.java;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.search.GlobalSearchScope;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import org.jetbrains.annotations.NotNull;

/**
 * Reports a configurer that a {@code @ConfiguredBy} binds but that configures no feature, rule or scenario of the
 * project's feature files, such as one whose tag no feature carries or whose {@code @Where} selects nothing: it never
 * runs. A configurer no {@code @ConfiguredBy} names is left to the unused-declaration inspection, as nothing refers to
 * it.
 *
 * <p>No fix is offered: what to change is the binding, or the features, rather than the class. A project without
 * feature files, such as a library of glue, reports nothing: its configurers are used elsewhere.</p>
 */
public final class UnusedConfigurerInspection extends LocalInspectionTool {

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        Project project = holder.getProject();
        GlobalSearchScope scope = GlobalSearchScope.projectScope(project);
        if (project.getService(GherkinFeatureUsages.class).featureFiles(scope).isEmpty()) {
            return PsiElementVisitor.EMPTY_VISITOR;
        }
        return new JavaElementVisitor() {
            @Override
            public void visitClass(@NotNull PsiClass psiClass) {
                PsiIdentifier name = psiClass.getNameIdentifier();
                if (name == null || !JavaPsiConfigurerReader.isConfigurer(psiClass)
                        || !JavaPsiConfigurerReader.isBound(psiClass, scope)) {
                    return;
                }
                // the processor stops at the first node, so false means there is one
                if (JavaGlueUsages.processConfigured(psiClass, scope, node -> false)) {
                    holder.registerProblem(name, PickleFlowJavaBundle.message("inspection.unused.configurer.problem"),
                            ProblemHighlightType.LIKE_UNUSED_SYMBOL);
                }
            }
        };
    }
}
