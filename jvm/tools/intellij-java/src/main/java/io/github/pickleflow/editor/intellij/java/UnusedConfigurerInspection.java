package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInspection.AbstractBaseUastLocalInspectionTool;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.search.GlobalSearchScope;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import org.jetbrains.uast.UClass;
import org.jspecify.annotations.Nullable;

/**
 * Reports a configurer, in JVM sources (Java, Kotlin, Groovy, read through UAST), that a {@code @ConfiguredBy} binds
 * but that configures no feature, rule or scenario of the project's feature files, such as one whose tag no feature
 * carries or whose {@code @Where} selects nothing: it never runs. A configurer no {@code @ConfiguredBy} names is left
 * to the unused-declaration inspection, as nothing refers to it.
 *
 * <p>No fix is offered: what to change is the binding, or the features, rather than the class. A project without
 * feature files, such as a library of glue, reports nothing: its configurers are used elsewhere.</p>
 */
public final class UnusedConfigurerInspection extends AbstractBaseUastLocalInspectionTool {

    /** Reads classes alone. */
    public UnusedConfigurerInspection() {
        super(UClass.class);
    }

    @Override
    public PsiElementVisitor buildVisitor(ProblemsHolder holder, boolean isOnTheFly) {
        Project project = holder.getProject();
        if (project.getService(GherkinFeatureUsages.class).featureFiles(GlobalSearchScope.projectScope(project))
                .isEmpty()) {
            return PsiElementVisitor.EMPTY_VISITOR;
        }
        return super.buildVisitor(holder, isOnTheFly);
    }

    @Override
    public ProblemDescriptor @Nullable [] checkClass(UClass type, InspectionManager manager, boolean isOnTheFly) {
        PsiElement name = GlueProblems.nameOf(type);
        PsiClass javaClass = type.getJavaPsi();
        GlobalSearchScope scope = GlobalSearchScope.projectScope(manager.getProject());
        if (name == null || !JavaPsiConfigurerReader.isConfigurer(javaClass)
                || !JavaPsiConfigurerReader.isBound(javaClass, scope)
                // the processor stops at the first node, so false means there is one
                || !JavaGlueUsages.processConfigured(javaClass, scope, node -> false)) {
            return null;
        }
        return new ProblemDescriptor[]{manager.createProblemDescriptor(name,
                PickleFlowJavaBundle.message("inspection.unused.configurer.problem"), isOnTheFly, LocalQuickFix.EMPTY_ARRAY,
                ProblemHighlightType.LIKE_UNUSED_SYMBOL)};
    }
}
