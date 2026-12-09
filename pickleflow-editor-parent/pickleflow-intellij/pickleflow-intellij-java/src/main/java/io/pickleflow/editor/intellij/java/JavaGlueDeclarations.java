package io.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiMethod;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.glue.annotation.api.Around;
import io.pickleflow.glue.annotation.api.DataTableType;
import io.pickleflow.glue.annotation.api.DefaultConverter;
import io.pickleflow.glue.annotation.api.DocStringType;
import io.pickleflow.glue.annotation.api.Glue;
import io.pickleflow.glue.annotation.api.Observer;
import io.pickleflow.glue.annotation.api.ParameterType;
import io.pickleflow.glue.annotation.api.Step;
import org.jetbrains.annotations.NotNull;

import java.util.HashSet;
import java.util.Set;

/**
 * What in Java source is PickleFlow glue: step definitions, hooks, converters, glue classes, and {@code @Meta} tag
 * types with their attributes. Each check reads the declaration's own annotations, resolving composed annotations
 * (such as {@code @Given}, meta-annotated with {@code @Step}) through their annotation types, and searches nothing.
 */
final class JavaGlueDeclarations {

    private static final String STEP = Step.class.getName();
    private static final String STEP_LIST = Step.List.class.getCanonicalName();
    private static final String META = Meta.class.getName();
    private static final String GLUE = Glue.class.getName();
    private static final Set<String> GLUE_METHOD_ANNOTATIONS = Set.of(
            STEP,
            STEP_LIST,
            Around.class.getName(),
            Observer.class.getName(),
            ParameterType.class.getName(),
            DataTableType.class.getName(),
            DocStringType.class.getName(),
            DefaultConverter.class.getName());

    private JavaGlueDeclarations() {}

    /**
     * @param method a method
     * @return whether it defines steps: an annotation of it is {@code @Step}, {@code @Step.List}, or composed with
     *         {@code @Step}
     */
    static boolean isStepDefinition(@NotNull PsiMethod method) {
        for (PsiAnnotation annotation : method.getAnnotations()) {
            if (STEP_LIST.equals(annotation.getQualifiedName())) {
                return true;
            }
            PsiClass type = annotation.resolveAnnotationType();
            if (type != null && isStepAnnotation(type)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param method a method
     * @return whether it is glue the runtime calls: a step definition, a hook, or a converter
     */
    static boolean isGlueMethod(@NotNull PsiMethod method) {
        for (PsiAnnotation annotation : method.getAnnotations()) {
            if (GLUE_METHOD_ANNOTATIONS.contains(annotation.getQualifiedName())) {
                return true;
            }
        }
        return isStepDefinition(method);
    }

    /**
     * @param psiClass a class
     * @return whether it is glue: annotated with {@code @Glue}, a {@code @Meta} tag type, or declaring glue methods
     */
    static boolean isGlueClass(@NotNull PsiClass psiClass) {
        if (isMetaAnnotation(psiClass) || psiClass.getAnnotation(GLUE) != null) {
            return true;
        }
        for (PsiMethod method : psiClass.getMethods()) {
            if (isGlueMethod(method)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param annotationClass an annotation type
     * @return whether it binds steps: it is {@code @Step}, or composed with it
     */
    static boolean isStepAnnotation(@NotNull PsiClass annotationClass) {
        return isOrComposes(annotationClass, STEP, new HashSet<>());
    }

    /**
     * @param psiClass a class
     * @return whether it is a {@code @Meta} tag type: an annotation type that is {@code @Meta}, or composed with it
     */
    static boolean isMetaAnnotation(@NotNull PsiClass psiClass) {
        return psiClass.isAnnotationType() && isOrComposes(psiClass, META, new HashSet<>());
    }

    /**
     * @param method a method
     * @return whether it is an attribute of a {@code @Meta} tag type
     */
    static boolean isMetaAttribute(@NotNull PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        return owner != null && isMetaAnnotation(owner);
    }

    /** Whether {@code annotationClass} is {@code target}, or is annotated, directly or through others, with it. */
    private static boolean isOrComposes(PsiClass annotationClass, String target, Set<String> visiting) {
        String name = annotationClass.getQualifiedName();
        if (name != null) {
            if (name.equals(target)) {
                return true;
            }
            if (!visiting.add(name)) {
                return false;
            }
        }
        for (PsiAnnotation annotation : annotationClass.getAnnotations()) {
            String annotationName = annotation.getQualifiedName();
            if (annotationName == null || annotationName.startsWith("java.lang.annotation.")) {
                continue;
            }
            if (annotationName.equals(target)) {
                return true;
            }
            PsiClass composed = annotation.resolveAnnotationType();
            if (composed != null && isOrComposes(composed, target, visiting)) {
                return true;
            }
        }
        return false;
    }
}
