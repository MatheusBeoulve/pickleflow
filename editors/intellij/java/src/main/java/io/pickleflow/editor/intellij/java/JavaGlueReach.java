package io.pickleflow.editor.intellij.java;

import com.intellij.openapi.externalSystem.util.ExternalSystemApiUtil;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiPackage;
import com.intellij.psi.PsiPackageStatement;
import com.intellij.psi.search.GlobalSearchScope;
import io.pickleflow.glue.annotation.api.Glue;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Which features and which glue a glue class's methods reach, as its {@code @Glue} visibility says: the editor's
 * reading of the rules the processor applies when it compiles (its {@code GlueReader.Reach}). The two are kept in
 * agreement by the shared {@code fixtures/visibility} expectations, which both sides' tests check.
 *
 * <ul>
 *   <li>{@code LIBRARY} glue reaches every feature and serves every glue of the build modules depending on its own.</li>
 *   <li>{@code PROJECT} glue reaches the features of its own build module, and serves its glue.</li>
 *   <li>{@code PACKAGE} glue reaches the features of its own package in its own build module, not its subpackages,
 *   and serves only {@code PACKAGE} glue of that package.</li>
 * </ul>
 *
 * @param visibility  the visibility in effect
 * @param packageName the glue class's package, empty for the default package
 * @param module      the build module the class is compiled in, or {@code null} for a library class
 * @param declaredBy  where the visibility in effect is written: a class, a {@code package-info.java}, or {@code null}
 *                    for the default {@code PROJECT}
 */
record JavaGlueReach(@NotNull Glue.Visibility visibility,
                     @NotNull String packageName,
                     @Nullable Module module,
                     @Nullable PsiElement declaredBy) {

    private static final String GLUE = Glue.class.getName();

    /** The reach of glue whose class is unknown, such as a method of no class: everything. */
    static final JavaGlueReach EVERYWHERE = new JavaGlueReach(Glue.Visibility.LIBRARY, "", null, null);

    JavaGlueReach {
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(packageName, "packageName");
    }

    /**
     * @param owner the class declaring glue methods, or {@code null}
     * @return its reach: a nested class's {@code @Glue} overrides its enclosing class's, which overrides its
     *         {@code package-info.java}'s, which overrides the default {@code PROJECT}
     */
    static @NotNull JavaGlueReach of(@Nullable PsiClass owner,
                                     @NotNull JavaPsiFacade facade,
                                     @NotNull PsiConstantEvaluationHelper eval) {
        if (owner == null) {
            return EVERYWHERE;
        }
        String packageName = owner.getContainingFile() instanceof PsiClassOwner classOwner
                ? classOwner.getPackageName()
                : "";
        Module module = ModuleUtilCore.findModuleForPsiElement(owner);
        for (PsiClass current = owner; current != null; current = current.getContainingClass()) {
            PsiAnnotation classGlue = current.getAnnotation(GLUE);
            if (classGlue != null) {
                return new JavaGlueReach(visibility(classGlue, eval), packageName, module, current);
            }
        }
        PsiAnnotation packageGlue = packageGlue(owner, packageName, module, facade);
        if (packageGlue != null) {
            return new JavaGlueReach(visibility(packageGlue, eval), packageName, module, packageGlue);
        }
        return new JavaGlueReach(Glue.Visibility.PROJECT, packageName, module, null);
    }

    /**
     * @param featureModule  the build module of the feature, or {@code null} when it is in none
     * @param featurePackage the feature's package, or {@code null} when it has none
     * @return whether this glue applies to the feature
     */
    boolean reaches(@Nullable Module featureModule, @Nullable String featurePackage) {
        return whyNotReaching(featureModule, featurePackage) == null;
    }

    /**
     * @return why this glue does not apply to the feature, as the predicate of a sentence whose subject is the glue
     *         ({@code is PACKAGE glue in package shop, which ...}), or {@code null} when it does apply
     */
    @Nullable String whyNotReaching(@Nullable Module featureModule, @Nullable String featurePackage) {
        if (visibility == Glue.Visibility.LIBRARY) {
            return null;
        }
        if (featureModule == null) {
            return "is " + describe() + ", and the feature is in no module: only LIBRARY glue reaches it";
        }
        if (!sameBuildModule(featureModule, module)) {
            return "is " + describe() + " of " + moduleName()
                    + ", and only LIBRARY glue reaches the features of other modules";
        }
        if (visibility == Glue.Visibility.PACKAGE && !packageName.equals(featurePackage)) {
            return "is " + describe() + ", which reaches only the features of that package, not those of "
                    + packageLabel(featurePackage);
        }
        return null;
    }

    /**
     * @param featureModule the build module of a feature this glue does not reach
     * @return the visibility that would make it reach the feature, or {@code null} if none would
     */
    @Nullable Glue.Visibility visibilityReaching(@Nullable Module featureModule) {
        if (featureModule == null) {
            return Glue.Visibility.LIBRARY;
        }
        return sameBuildModule(featureModule, module) ? Glue.Visibility.PROJECT : Glue.Visibility.LIBRARY;
    }

    /**
     * @param step the reach of a step definition using this converter
     * @return whether this converter may serve it: whether it reaches every feature the step reaches
     */
    boolean covers(@NotNull JavaGlueReach step) {
        if (visibility == Glue.Visibility.LIBRARY) {
            return true;
        }
        if (!sameBuildModule(step.module, module)) {
            return false;
        }
        return visibility != Glue.Visibility.PACKAGE
                || (step.visibility == Glue.Visibility.PACKAGE && packageName.equals(step.packageName));
    }

    /**
     * @param step the reach of a step this converter does not {@linkplain #covers cover}
     * @return the visibility that would make this converter serve it
     */
    @NotNull Glue.Visibility visibilityCovering(@NotNull JavaGlueReach step) {
        return sameBuildModule(step.module, module) && step.visibility != Glue.Visibility.LIBRARY
                ? Glue.Visibility.PROJECT
                : Glue.Visibility.LIBRARY;
    }

    /**
     * @param other the reach of another declaration
     * @return whether some feature or glue is reached by both, so the two may not declare the same thing
     */
    boolean overlaps(@NotNull JavaGlueReach other) {
        if (visibility != Glue.Visibility.LIBRARY && other.visibility != Glue.Visibility.LIBRARY
                && !sameBuildModule(module, other.module)) {
            return false;
        }
        return visibility != Glue.Visibility.PACKAGE || other.visibility != Glue.Visibility.PACKAGE
                || packageName.equals(other.packageName);
    }

    /**
     * @return a rank for ordering glue closest first: package glue, then project glue, then library glue
     */
    int closeness() {
        return switch (visibility) {
            case PACKAGE -> 0;
            case PROJECT -> 1;
            case LIBRARY -> 2;
        };
    }

    /** @return the reach for a person, such as {@code PACKAGE glue in com.acme.payments} */
    @NotNull String describe() {
        return visibility + " glue in " + packageLabel(packageName);
    }

    private String moduleName() {
        return module != null ? "module " + module.getName() : "a library";
    }

    private static String packageLabel(@Nullable String packageName) {
        return packageName == null || packageName.isEmpty() ? "the default package" : "package " + packageName;
    }

    /**
     * Whether two IntelliJ modules are the same build module: the same module, or source sets ({@code main},
     * {@code test}) of one Maven or Gradle project. A library class ({@code null}) is in no build module of the
     * project.
     */
    static boolean sameBuildModule(@Nullable Module a, @Nullable Module b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        try {
            String aPath = ExternalSystemApiUtil.getExternalProjectPath(a);
            String bPath = ExternalSystemApiUtil.getExternalProjectPath(b);
            return aPath != null && aPath.equals(bPath);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static @Nullable PsiAnnotation packageGlue(@NotNull PsiClass owner,
                                                       @NotNull String packageName,
                                                       @Nullable Module module,
                                                       @NotNull JavaPsiFacade facade) {
        PsiFile file = owner.getContainingFile();
        PsiDirectory dir = file != null ? file.getContainingDirectory() : null;
        if (dir != null) {
            PsiAnnotation glue = packageInfoGlue(dir);
            if (glue != null) {
                return glue;
            }
        }
        if (packageName.isEmpty()) {
            return null;
        }
        PsiPackage pkg = facade.findPackage(packageName);
        if (pkg == null) {
            return null;
        }
        if (module != null) {
            for (PsiDirectory pkgDir : pkg.getDirectories(GlobalSearchScope.moduleScope(module))) {
                PsiAnnotation glue = packageInfoGlue(pkgDir);
                if (glue != null) {
                    return glue;
                }
            }
            return null;
        }
        PsiModifierList annotations = pkg.getAnnotationList();
        return annotations != null ? annotations.findAnnotation(GLUE) : null;
    }

    private static @Nullable PsiAnnotation packageInfoGlue(@NotNull PsiDirectory dir) {
        if (!(dir.findFile("package-info.java") instanceof PsiJavaFile packageInfo)) {
            return null;
        }
        PsiPackageStatement statement = packageInfo.getPackageStatement();
        PsiModifierList annotations = statement != null ? statement.getAnnotationList() : null;
        return annotations != null ? annotations.findAnnotation(GLUE) : null;
    }

    private static @NotNull Glue.Visibility visibility(@NotNull PsiAnnotation glue,
                                                       @NotNull PsiConstantEvaluationHelper eval) {
        Object value = JavaPsiAnnotationHelper.evaluate(glue.findAttributeValue("visibility"), eval);
        if (value instanceof String name) {
            try {
                return Glue.Visibility.valueOf(name);
            } catch (IllegalArgumentException ignored) {
                // while the source is being edited
            }
        }
        return Glue.Visibility.PROJECT;
    }
}
