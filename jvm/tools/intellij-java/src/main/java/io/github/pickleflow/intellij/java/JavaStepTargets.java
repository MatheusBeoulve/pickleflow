package io.github.pickleflow.intellij.java;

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
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNameHelper;
import com.intellij.psi.search.GlobalSearchScope;
import io.github.pickleflow.glue.model.api.GlueStep;
import org.jetbrains.jps.model.java.JavaSourceRootProperties;
import org.jetbrains.jps.model.java.JavaSourceRootType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Where a new step definition for a feature can go, best first:
 * <ol>
 *   <li>the glue classes of the feature's module, in Java, Kotlin or Groovy, that already define steps and reach the
 *   feature, as the shared glue rules read them, those of the feature's own package first;</li>
 *   <li>a class named after the feature ({@code cart.feature} gives {@code CartSteps}) in the feature's package, under
 *   a source root of the feature's module: a test root for a feature among tests, never a resource root, nor one
 *   of generated sources; written in the language the module's glue is written in, under a root named for it if
 *   there is one ({@code src/test/kotlin}).</li>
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
    static List<JavaStepTarget> of(PsiFile featureFile) {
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
        GlueSourceText.Language language = glueLanguage(module);
        PsiDirectory root = sourceRoot(module, original.getVirtualFile(), featurePackage, language);
        if (root != null) {
            String className = className(original.getName());
            boolean listed = targets.stream().anyMatch(target ->
                    target.packageName().equals(featurePackage) && target.className().equals(className));
            if (!listed) {
                targets.add(new JavaStepTarget.NewClass(root, featurePackage, className, language));
            }
        }
        return List.copyOf(targets);
    }

    /**
     * Whether a step definition for {@code featureFile} can go anywhere, without searching for glue: the feature is in
     * a module with a Java source root, and PickleFlow's {@code @Step} is on the module's class path.
     */
    static boolean anyFor(PsiFile featureFile) {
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
        return PsiNameHelper.getInstance(project).isQualifiedName(resolved) ? resolved : "";
    }

    /**
     * The writable Java classes of {@code module} defining PickleFlow steps that reach its features of
     * {@code featurePackage}, as the shared glue rules read the module's steps and their reach; those refused for
     * converters their reach does not cover included, as their class still reaches the feature.
     */
    private static List<PsiClass> glueClasses(Module module, String featurePackage) {
        PsiModuleGlue glue = JavaPsiGlueContributor.moduleGlue(module.getProject(), module);
        List<GlueStep<PsiClass, PsiMethod>> steps = new ArrayList<>(glue.glue().steps());
        steps.addAll(glue.glue().brokenSteps());
        Set<PsiClass> classes = new LinkedHashSet<>();
        for (GlueStep<PsiClass, PsiMethod> step : steps) {
            PsiClass owner = step.owner();
            // a class a method can be written into, in Java, Kotlin or Groovy, of this module, defining PickleFlow
            // steps (not Cucumber's)
            if (isWritableGlue(owner, module)
                    && JavaGlueDeclarations.isStepDefinition(step.method())
                    && glue.reaches(step.reach(), featurePackage)) {
                classes.add(owner);
            }
        }
        List<PsiClass> sorted = new ArrayList<>(classes);
        sorted.sort(Comparator
                .comparing((PsiClass owner) -> !featurePackage.equals(packageName(owner)))
                .thenComparing(owner -> Objects.requireNonNull(owner.getQualifiedName())));
        return sorted;
    }

    /** Whether {@code owner} is a class of {@code module} written in a language a step method can be added in. */
    private static boolean isWritableGlue(PsiClass owner, Module module) {
        PsiElement source = source(owner);
        return owner.getQualifiedName() != null && source.isWritable() && language(owner) != null
                && module.equals(ModuleUtilCore.findModuleForPsiElement(source));
    }

    /**
     * The language a new glue class of {@code module} is written in: the one its PickleFlow step classes are written
     * in, the most of them, Java when they are as many or there is none.
     */
    private static GlueSourceText.Language glueLanguage(Module module) {
        PsiModuleGlue glue = JavaPsiGlueContributor.moduleGlue(module.getProject(), module);
        Map<GlueSourceText.Language, Set<PsiClass>> byLanguage = new EnumMap<>(GlueSourceText.Language.class);
        for (GlueStep<PsiClass, PsiMethod> step : glue.glue().steps()) {
            PsiClass owner = step.owner();
            GlueSourceText.Language language = language(owner);
            if (language != null && isWritableGlue(owner, module)
                    && JavaGlueDeclarations.isStepDefinition(step.method())) {
                byLanguage.computeIfAbsent(language, unused -> new HashSet<>()).add(owner);
            }
        }
        GlueSourceText.Language chosen = GlueSourceText.Language.JAVA;
        int most = byLanguage.getOrDefault(chosen, Set.of()).size();
        for (Map.Entry<GlueSourceText.Language, Set<PsiClass>> entry : byLanguage.entrySet()) {
            if (entry.getValue().size() > most) {
                chosen = entry.getKey();
                most = entry.getValue().size();
            }
        }
        return chosen;
    }

    /** @return the language {@code type} is written in, or {@code null} for one a step cannot be added in */
    static GlueSourceText.@Nullable Language language(PsiClass type) {
        return GlueSourceText.Language.of(source(type).getContainingFile());
    }

    /** @return {@code type}'s package, as its qualified name says, empty for the default package */
    static String packageName(PsiClass type) {
        PsiClass top = type;
        while (top.getContainingClass() != null) {
            top = top.getContainingClass();
        }
        if (source(top).getContainingFile() instanceof PsiClassOwner file) {
            return file.getPackageName();
        }
        String qualified = top.getQualifiedName();
        return qualified == null ? "" : GlueSourceText.packageOf(qualified);
    }

    /** The class as written: a Kotlin class for its light class, else the class itself. */
    private static PsiElement source(PsiClass type) {
        PsiElement navigation = type.getNavigationElement();
        return navigation != null ? navigation : type;
    }

    /**
     * The Java source root a new glue class goes under: of the feature's kind (test or production) if there is one,
     * else of the other; one whose package prefix the feature's package is in.
     */
    private static @Nullable PsiDirectory sourceRoot(Module module, @Nullable VirtualFile feature,
                                                     String featurePackage, GlueSourceText.Language language) {
        Project project = module.getProject();
        boolean test = feature != null && ProjectFileIndex.getInstance(project).isInTestSourceContent(feature);
        // of each kind, a root named for the language first, such as src/test/kotlin for Kotlin
        List<SourceFolder> folders = new ArrayList<>(languageFirst(sourceFolders(module, test), language));
        folders.addAll(languageFirst(sourceFolders(module, !test), language));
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

    private static List<SourceFolder> languageFirst(List<SourceFolder> folders, GlueSourceText.Language language) {
        List<SourceFolder> sorted = new ArrayList<>(folders);
        sorted.sort(Comparator.comparing((SourceFolder folder) ->
                !language.sourceDirectory().equals(Objects.requireNonNull(folder.getFile()).getName())));
        return sorted;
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
    static String className(String featureFileName) {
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
