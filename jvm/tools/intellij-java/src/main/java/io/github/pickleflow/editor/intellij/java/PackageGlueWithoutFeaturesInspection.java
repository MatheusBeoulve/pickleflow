package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInspection.AbstractBaseUastLocalInspectionTool;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiPackageStatement;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.github.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.Visibility;
import org.jetbrains.annotations.Nls;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UClass;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

/**
 * Warns of {@code @Glue(visibility = PACKAGE)}, on a class of JVM sources or in a {@code package-info.java}, in a
 * package where its build module has no feature, which the glue therefore reaches none of: an editor's advice, which
 * the build, reading no features with the glue, does not give.
 */
public final class PackageGlueWithoutFeaturesInspection extends AbstractBaseUastLocalInspectionTool {

    private static final String GLUE = Glue.class.getName();

    /** Reads classes alone. */
    public PackageGlueWithoutFeaturesInspection() {
        super(UClass.class);
    }

    @Override
    public PsiElementVisitor buildVisitor(ProblemsHolder holder, boolean isOnTheFly) {
        if (holder.getFile() instanceof PsiJavaFile file && PsiPackage.PACKAGE_INFO_FILE.equals(file.getName())) {
            // a package-info.java, which glue of the package without its own @Glue takes, declares no class
            return new JavaElementVisitor() {
                @Override
                public void visitPackageStatement(PsiPackageStatement statement) {
                    PsiModifierList annotations = statement.getAnnotationList();
                    PsiAnnotation glue = annotations != null ? annotations.findAnnotation(GLUE) : null;
                    if (glue == null) {
                        return;
                    }
                    Object value = UastAnnotationReader.evaluate(glue.findAttributeValue("visibility"),
                            JavaPsiFacade.getInstance(statement.getProject()).getConstantEvaluationHelper());
                    String problem = Glue.Visibility.PACKAGE.name().equals(value)
                            ? problem(glue, statement.getPackageName()) : null;
                    if (problem != null) {
                        holder.registerProblem(glue, problem);
                    }
                }
            };
        }
        return super.buildVisitor(holder, isOnTheFly);
    }

    @Override
    public ProblemDescriptor @Nullable [] checkClass(UClass type, InspectionManager manager, boolean isOnTheFly) {
        UAnnotation glue = type.findAnnotation(GLUE);
        PsiElement written = glue != null ? glue.getSourcePsi() : null;
        if (written == null) {
            return null;
        }
        // what the rules make of it: its own visibility
        Reach reach = GlueProblems.moduleGlue(written).reach(type.getJavaPsi());
        String problem = reach.visibility() == Visibility.PACKAGE ? problem(written, reach.packageName()) : null;
        return problem == null ? null : new ProblemDescriptor[]{manager.createProblemDescriptor(written, problem,
                isOnTheFly, LocalQuickFix.EMPTY_ARRAY, ProblemHighlightType.GENERIC_ERROR_OR_WARNING)};
    }

    /** What is shown of PACKAGE glue written at {@code written} in {@code packageName}; {@code null} if nothing. */
    private static @Nls @Nullable String problem(PsiElement written, String packageName) {
        Module module = ModuleUtilCore.findModuleForPsiElement(written);
        if (module == null || featurePackages(module).contains(packageName)) {
            return null;
        }
        return packageName.isEmpty()
                ? PickleFlowJavaBundle.message("glue.package.without.features.default")
                : PickleFlowJavaBundle.message("glue.package.without.features", packageName);
    }

    /**
     * The packages of the features of {@code module}'s build module, kept until a file is created, moved or deleted,
     * or the project's roots change.
     */
    private static Set<String> featurePackages(Module module) {
        Project project = module.getProject();
        return CachedValuesManager.getManager(project).getCachedValue(module, () -> CachedValueProvider.Result.create(
                readFeaturePackages(module),
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS, ProjectRootManager.getInstance(project)));
    }

    private static Set<String> readFeaturePackages(Module module) {
        Project project = module.getProject();
        GherkinFeatureUsages features = project.getService(GherkinFeatureUsages.class);
        PsiManager psiManager = PsiManager.getInstance(project);
        Set<String> packages = new HashSet<>();
        for (Module candidate : ModuleManager.getInstance(project).getModules()) {
            if (!JavaGlueReach.sameBuildModule(candidate, module)) {
                continue;
            }
            for (VirtualFile file : features.featureFiles(GlobalSearchScope.moduleScope(candidate))) {
                PsiFile feature = psiManager.findFile(file);
                if (feature != null) {
                    packages.add(JavaPsiGlueContributor.resolveFeaturePackage(project, feature));
                }
            }
        }
        return Set.copyOf(packages);
    }
}
