package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.impl.quickfix.SafeDeleteFix;
import com.intellij.codeInspection.AbstractBaseUastLocalInspectionTool;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import org.jetbrains.annotations.Nls;
import org.jetbrains.uast.UMethod;
import org.jspecify.annotations.Nullable;

/**
 * Reports a glue method of one kind, in JVM sources (Java, Kotlin, Groovy, read through UAST), that no feature file
 * uses (see {@link #used}), which the unused-declaration inspection never does, as glue is used implicitly; it offers
 * to safe delete the method.
 *
 * <p>A project without feature files, such as a library of glue, reports nothing: its glue is used elsewhere. Which
 * feature uses what comes from {@link GherkinFeatureUsages}, which keeps it per feature file, and the search stops at
 * the first use.</p>
 */
abstract class UnusedGlueInspection extends AbstractBaseUastLocalInspectionTool {

    /** @return whether {@code method} is of the kind this inspection checks */
    protected abstract boolean checks(PsiMethod method);

    /**
     * @return whether a feature of {@code scope} uses {@code method}: by default, whether one refers to it
     */
    protected boolean used(PsiMethod method, GlobalSearchScope scope) {
        // the processor stops at the first reference, so false means there is one
        return !JavaGlueUsages.process(method, scope, reference -> false);
    }

    /** @return the problem reported on an unused method */
    protected abstract @Nls String problem();

    /** Reads methods alone. */
    UnusedGlueInspection() {
        super(UMethod.class);
    }

    @Override
    public final PsiElementVisitor buildVisitor(ProblemsHolder holder, boolean isOnTheFly) {
        Project project = holder.getProject();
        if (project.getService(GherkinFeatureUsages.class).featureFiles(GlobalSearchScope.projectScope(project))
                .isEmpty()) {
            return PsiElementVisitor.EMPTY_VISITOR;
        }
        return super.buildVisitor(holder, isOnTheFly);
    }

    @Override
    public final ProblemDescriptor @Nullable [] checkMethod(UMethod method, InspectionManager manager,
                                                           boolean isOnTheFly) {
        PsiElement name = GlueProblems.nameOf(method);
        PsiElement source = method.getSourcePsi();
        PsiMethod javaMethod = method.getJavaPsi();
        if (name == null || source == null || !checks(javaMethod)
                || used(javaMethod, GlobalSearchScope.projectScope(manager.getProject()))) {
            return null;
        }
        return new ProblemDescriptor[]{manager.createProblemDescriptor(name, problem(), new SafeDeleteFix(source),
                ProblemHighlightType.LIKE_UNUSED_SYMBOL, isOnTheFly)};
    }
}
