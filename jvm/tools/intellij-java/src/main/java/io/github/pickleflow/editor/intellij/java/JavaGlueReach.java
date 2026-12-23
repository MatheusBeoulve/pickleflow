package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.externalSystem.util.ExternalSystemApiUtil;
import com.intellij.openapi.module.Module;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.Visibility;
import io.github.pickleflow.glue.rules.Reaches;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * A reach the shared glue rules decided ({@link io.github.pickleflow.glue.rules.Reaches#of}), as the editor words it: with
 * the IntelliJ module its glue is in, so it can say why glue does not reach a feature and which visibility would.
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
 * @param module      the module the class is compiled in, or {@code null} for a library class
 */
record JavaGlueReach(Glue.Visibility visibility,
                     String packageName,
                     @Nullable Module module) {

    /** The reach of glue whose class is unknown, such as a method of no class: everything. */
    static final JavaGlueReach EVERYWHERE = new JavaGlueReach(Glue.Visibility.LIBRARY, "", null);

    JavaGlueReach {
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(packageName, "packageName");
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
     * @return the visibility that would make it reach the feature
     */
    Glue.Visibility visibilityReaching(@Nullable Module featureModule) {
        if (featureModule == null) {
            return Glue.Visibility.LIBRARY;
        }
        return sameBuildModule(featureModule, module) ? Glue.Visibility.PROJECT : Glue.Visibility.LIBRARY;
    }

    /**
     * @param step the reach of a step this converter does not cover ({@link io.github.pickleflow.glue.rules.Reaches#covers})
     * @return the visibility that would make this converter serve it
     */
    Glue.Visibility visibilityCovering(JavaGlueReach step) {
        return sameBuildModule(step.module, module) && step.visibility != Glue.Visibility.LIBRARY
                ? Glue.Visibility.PROJECT
                : Glue.Visibility.LIBRARY;
    }

    /** @return the reach for a person, such as {@code PACKAGE glue in com.acme.payments} */
    String describe() {
        return Reaches.describe(new Reach(Visibility.valueOf(visibility.name()), packageName, null));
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

}
