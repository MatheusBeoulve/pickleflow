package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.impl.quickfix.SafeDeleteFix;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;

/**
 * Reports a glue method of one kind that no feature file uses (see {@link #used}), which the unused-declaration
 * inspection never does, as glue is used implicitly; it offers to safe delete the method.
 *
 * <p>A project without feature files, such as a library of glue, reports nothing: its glue is used elsewhere. Which
 * feature uses what comes from {@link GherkinFeatureUsages}, which keeps it per feature file, and the search stops at
 * the first use.</p>
 */
abstract class UnusedGlueInspection extends LocalInspectionTool {

    /** @return whether {@code method} is of the kind this inspection checks */
    protected abstract boolean checks(@NotNull PsiMethod method);

    /**
     * @return whether a feature of {@code scope} uses {@code method}: by default, whether one refers to it
     */
    protected boolean used(@NotNull PsiMethod method, @NotNull GlobalSearchScope scope) {
        // the processor stops at the first reference, so false means there is one
        return !JavaGlueUsages.process(method, scope, reference -> false);
    }

    /** @return the problem reported on an unused method */
    protected abstract @Nls @NotNull String problem();

    @Override
    public final @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        Project project = holder.getProject();
        GherkinFeatureUsages usages = project.getService(GherkinFeatureUsages.class);
        GlobalSearchScope scope = GlobalSearchScope.projectScope(project);
        if (usages.featureFiles(scope).isEmpty()) {
            return PsiElementVisitor.EMPTY_VISITOR;
        }
        return new JavaElementVisitor() {
            @Override
            public void visitMethod(@NotNull PsiMethod method) {
                PsiIdentifier name = method.getNameIdentifier();
                if (name == null || !checks(method)) {
                    return;
                }
                if (!used(method, scope)) {
                    holder.registerProblem(name, problem(), ProblemHighlightType.LIKE_UNUSED_SYMBOL,
                            new SafeDeleteFix(method));
                }
            }
        };
    }
}
