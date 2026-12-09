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
import org.jetbrains.annotations.NotNull;

/**
 * Reports a step definition that no step of the project's feature files matches, which the unused-declaration
 * inspection never does, as glue is used implicitly. It offers to safe delete the method.
 *
 * <p>A project without feature files, such as a library of steps, reports nothing: its steps are used elsewhere.
 * Which feature uses what comes from {@link GherkinFeatureUsages}, which keeps it per feature file, and the search
 * stops at the first use.</p>
 */
public final class UnusedStepDefinitionInspection extends LocalInspectionTool {

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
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
                if (name == null || !JavaGlueDeclarations.isStepDefinition(method)) {
                    return;
                }
                // the processor stops at the first reference, so true means there is none
                if (usages.processReferences(method, scope, reference -> false)) {
                    holder.registerProblem(name,
                            PickleFlowJavaBundle.message("inspection.unused.step.definition.problem"),
                            ProblemHighlightType.LIKE_UNUSED_SYMBOL,
                            new SafeDeleteFix(method));
                }
            }
        };
    }
}
