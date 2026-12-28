package io.github.pickleflow.intellij.java;

import com.intellij.openapi.util.Key;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.util.CachedValue;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.PropertyKey;
import org.jetbrains.uast.UClass;
import org.jetbrains.uast.UElement;
import org.jetbrains.uast.UMethod;
import org.jetbrains.uast.UastContextKt;
import org.jspecify.annotations.Nullable;

/**
 * The kinds of glue a person sees feature uses of, each with its own gutter icon and Code Vision hint, which Settings
 * turns on or off by kind, under the same name in both places.
 */
enum GlueKind {

    /** Step definitions, used by the steps they match. */
    STEPS("pickleflow.glue.steps", "glue.uses.steps.name", "glue.uses.steps.description", "glue.uses.steps.title"),
    /** Parameter types and table or DocString converters, used by the steps and Examples values they convert. */
    CONVERTERS("pickleflow.glue.converters", "glue.uses.converters.name", "glue.uses.converters.description",
            "glue.uses.converters.title"),
    /** {@code @Meta} tag types, used by the tags naming them, and policies, by the tags of the types given them. */
    TAGS("pickleflow.glue.tags", "glue.uses.tags.name", "glue.uses.tags.description", "glue.uses.tags.title"),
    /** Hooks, which wrap features, rules and scenarios. */
    HOOKS("pickleflow.glue.hooks", "glue.uses.hooks.name", "glue.uses.hooks.description", "glue.uses.hooks.title"),
    /** Configurers, which configure the features, rules and scenarios their tags or queries bind them to. */
    CONFIGURERS("pickleflow.glue.configurers", "glue.uses.configurers.name", "glue.uses.configurers.description",
            "glue.uses.configurers.title");

    private static final Key<CachedValue<GlueKind>> KEY = Key.create("pickleflow.glue.kind");

    private final String codeVisionGroup;
    private final String nameKey;
    private final String descriptionKey;
    private final String titleKey;

    GlueKind(String codeVisionGroup,
             @PropertyKey(resourceBundle = PickleFlowJavaBundle.PATH) String nameKey,
             @PropertyKey(resourceBundle = PickleFlowJavaBundle.PATH) String descriptionKey,
             @PropertyKey(resourceBundle = PickleFlowJavaBundle.PATH) String titleKey) {
        this.codeVisionGroup = codeVisionGroup;
        this.nameKey = nameKey;
        this.descriptionKey = descriptionKey;
        this.titleKey = titleKey;
    }

    /**
     * Every gutter and Code Vision provider asks this of every method and class, so the answer is kept per declaration
     * until the project's Java declarations change, and a method with no annotation is answered at once.
     *
     * @param declaration the Java view of a method or class
     * @return the kind of glue {@code declaration} is, or {@code null} when it is none
     */
    static @Nullable GlueKind of(PsiElement declaration) {
        boolean candidate = declaration instanceof PsiMethod method
                ? method.getModifierList().getAnnotations().length > 0
                : declaration instanceof PsiClass;
        if (!candidate) {
            return null;
        }
        // kept on the declaration as written, as the Java view of a Kotlin function may be made anew each time; the
        // value is read from the Java view current when it is, never from the one asked first, which an edit retires
        PsiElement written = written(declaration);
        JavaGlueModificationTracker tracker = JavaGlueModificationTracker.getInstance(declaration.getProject());
        return CachedValuesManager.getManager(declaration.getProject()).getCachedValue(written, KEY, () -> {
            PsiElement view = javaView(written);
            return CachedValueProvider.Result.create(view == null ? null : read(view), tracker);
        }, false);
    }

    /** @return the declaration as written in the sources, which outlives a Java view made of it */
    static PsiElement written(PsiElement declaration) {
        PsiElement source = declaration.getNavigationElement();
        return source != null ? source : declaration;
    }

    /**
     * @param written a declaration as written in the sources
     * @return its Java view as it is now: itself for Java and Groovy, else the method or class UAST makes of it, or
     *         {@code null} when it is neither
     */
    static @Nullable PsiElement javaView(PsiElement written) {
        if (written instanceof PsiMethod || written instanceof PsiClass) {
            return written;
        }
        UElement element = UastContextKt.toUElement(written);
        if (element instanceof UMethod method) {
            return method.getJavaPsi();
        }
        return element instanceof UClass type ? type.getJavaPsi() : null;
    }

    private static @Nullable GlueKind read(PsiElement declaration) {
        if (declaration instanceof PsiMethod method) {
            if (JavaGlueDeclarations.isStepDefinition(method)) {
                return STEPS;
            }
            if (JavaGlueDeclarations.isParameterType(method) || JavaGlueDeclarations.isArgumentConverter(method)) {
                return CONVERTERS;
            }
            return JavaGlueDeclarations.isHook(method) ? HOOKS : null;
        }
        PsiClass psiClass = (PsiClass) declaration;
        if (JavaGlueDeclarations.isMetaAnnotation(psiClass) || JavaGlueUsages.isMiddleware(psiClass)) {
            return TAGS;
        }
        return JavaPsiConfigurerReader.isConfigurer(psiClass) ? CONFIGURERS : null;
    }

    /** @return the Code Vision group of this kind, whose setting turns its hints on or off */
    String codeVisionGroup() {
        return codeVisionGroup;
    }

    /** @return the name of this kind's gutter icon and Code Vision group in Settings */
    @Nls String settingName() {
        return PickleFlowJavaBundle.message(nameKey);
    }

    /** @return what this kind's gutter icon and Code Vision hint show, for its Code Vision group in Settings */
    @Nls String settingDescription() {
        return PickleFlowJavaBundle.message(descriptionKey);
    }

    /** @return the title of the popup listing the uses of the declaration named {@code name} */
    @Nls String popupTitle(String name) {
        return PickleFlowJavaBundle.message(titleKey, name);
    }
}
