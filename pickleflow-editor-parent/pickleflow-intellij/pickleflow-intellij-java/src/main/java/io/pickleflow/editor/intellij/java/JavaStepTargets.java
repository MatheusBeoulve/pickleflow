package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.PackageIndex;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.SourceFolder;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNameHelper;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.jps.model.java.JavaSourceRootProperties;
import org.jetbrains.jps.model.java.JavaSourceRootType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Where a new step definition for a feature can go, best first:
 * <ol>
 *   <li>the glue classes of the feature's module that already define steps and reach the feature, those of the
 *   feature's own package first;</li>
 *   <li>a class named after the feature ({@code cart.feature} gives {@code CartSteps}) in the feature's package, under
 *   a Java source root of the feature's module: a test root for a feature among tests, never a resource root, nor one
 *   of generated sources.</li>
 * </ol>
 * Requires a read action and smart mode.
 */
final class JavaStepTargets {

    private JavaStepTargets() {}

    /**
     * @param featureFile a feature file
     * @return where a step definition for it can go, best first; empty when it is in no module, or the module has no
     *         Java source root
     */
    static @NotNull List<JavaStepTarget> of(@NotNull PsiFile featureFile) {
        PsiFile original = featureFile.getOriginalFile();
        Module module = ModuleUtilCore.findModuleForFile(original);
        if (module == null) {
            return List.of();
        }
        Project project = module.getProject();
        String featurePackage = packageOf(project, original);
        List<JavaStepTarget> targets = new ArrayList<>();
        for (PsiClass glue : glueClasses(module, featurePackage)) {
            targets.add(new JavaStepTarget.ExistingClass(glue));
        }
        PsiDirectory root = sourceRoot(module, original.getVirtualFile(), featurePackage);
        if (root != null) {
            String className = className(original.getName());
            boolean listed = targets.stream().anyMatch(target ->
                    target.packageName().equals(featurePackage) && target.className().equals(className));
            if (!listed) {
                targets.add(new JavaStepTarget.NewClass(root, featurePackage, className));
            }
        }
        return List.copyOf(targets);
    }

    /**
     * Whether a step definition for {@code featureFile} can go anywhere, without searching for glue: the feature is in
     * a module with a Java source root, and PickleFlow's {@code @Step} is on the module's class path.
     */
    static boolean anyFor(@NotNull PsiFile featureFile) {
        PsiFile original = featureFile.getOriginalFile();
        Module module = ModuleUtilCore.findModuleForFile(original);
        return module != null
                && !sourceFolders(module, false).isEmpty()
                && JavaPsiFacade.getInstance(module.getProject()).findClass(JavaPsiStepReader.STEP,
                GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true)) != null;
    }

    /** The feature's package, or the default package when its directory names no valid one. */
    private static String packageOf(Project project, PsiFile feature) {
        String resolved = JavaPsiGlueContributor.resolveFeaturePackage(project, feature);
        return resolved != null && PsiNameHelper.getInstance(project).isQualifiedName(resolved) ? resolved : "";
    }

    /** The writable classes of {@code module} defining steps that reach its features of {@code featurePackage}. */
    private static List<PsiClass> glueClasses(Module module, String featurePackage) {
        Project project = module.getProject();
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        GlobalSearchScope withLibraries = GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true);
        PsiClass step = facade.findClass(JavaPsiStepReader.STEP, withLibraries);
        if (step == null) {
            return List.of();
        }
        Set<PsiClass> carriers = new LinkedHashSet<>(JavaPsiStepReader.discoverStepCarriers(step, withLibraries));
        PsiClass stepList = facade.findClass(JavaPsiStepReader.STEP_LIST, withLibraries);
        if (stepList != null) {
            carriers.add(stepList);
        }
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();
        GlobalSearchScope own = GlobalSearchScope.moduleScope(module);
        Set<PsiClass> classes = new LinkedHashSet<>();
        for (PsiClass carrier : carriers) {
            for (PsiMethod method : AnnotatedElementsSearch.searchPsiMethods(carrier, own).findAll()) {
                PsiClass owner = method.getContainingClass();
                if (owner != null && owner.isWritable() && owner.getQualifiedName() != null
                        && JavaGlueReach.of(owner, facade, eval).reaches(module, featurePackage)) {
                    classes.add(owner);
                }
            }
        }
        List<PsiClass> sorted = new ArrayList<>(classes);
        sorted.sort(Comparator
                .comparing((PsiClass glue) -> !(glue.getContainingFile() instanceof PsiClassOwner file
                        && featurePackage.equals(file.getPackageName())))
                .thenComparing(glue -> Objects.requireNonNull(glue.getQualifiedName())));
        return sorted;
    }

    /**
     * The Java source root a new glue class goes under: of the feature's kind (test or production) if there is one,
     * else of the other; one whose package prefix the feature's package is in.
     */
    private static @Nullable PsiDirectory sourceRoot(Module module, @Nullable VirtualFile feature,
                                                     String featurePackage) {
        Project project = module.getProject();
        boolean test = feature != null && ProjectFileIndex.getInstance(project).isInTestSourceContent(feature);
        List<SourceFolder> folders = new ArrayList<>(sourceFolders(module, test));
        folders.addAll(sourceFolders(module, !test));
        PsiManager psiManager = PsiManager.getInstance(project);
        for (SourceFolder folder : folders) {
            VirtualFile root = Objects.requireNonNull(folder.getFile());
            String prefix = PackageIndex.getInstance(project).getPackageNameByDirectory(root);
            if (prefix == null || prefix.isEmpty() || featurePackage.equals(prefix)
                    || featurePackage.startsWith(prefix + ".")) {
                PsiDirectory directory = psiManager.findDirectory(root);
                if (directory != null) {
                    return directory;
                }
            }
        }
        return null;
    }

    /** The module's existing Java source roots, not of generated sources, of tests or of production. */
    private static List<SourceFolder> sourceFolders(Module module, boolean test) {
        JavaSourceRootType type = test ? JavaSourceRootType.TEST_SOURCE : JavaSourceRootType.SOURCE;
        List<SourceFolder> folders = new ArrayList<>();
        for (ContentEntry entry : ModuleRootManager.getInstance(module).getContentEntries()) {
            for (SourceFolder folder : entry.getSourceFolders(type)) {
                boolean generated = folder.getJpsElement().getProperties() instanceof JavaSourceRootProperties properties
                        && properties.isForGeneratedSources();
                if (folder.getFile() != null && !generated) {
                    folders.add(folder);
                }
            }
        }
        return folders;
    }

    /** {@code CartSteps} for {@code cart.feature}, {@code CheckoutFlowSteps} for {@code checkout-flow.feature}. */
    static @NotNull String className(@NotNull String featureFileName) {
        int dot = featureFileName.indexOf('.');
        String stem = dot > 0 ? featureFileName.substring(0, dot) : featureFileName;
        StringBuilder name = new StringBuilder();
        boolean upper = true;
        for (int i = 0; i < stem.length(); i++) {
            char c = stem.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                name.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            } else {
                upper = true;
            }
        }
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.charAt(0))) {
            name.insert(0, "Feature");
        }
        return name.append("Steps").toString();
    }
}
