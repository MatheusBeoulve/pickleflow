package io.github.pickleflow.intellij.java;

import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiMethod;
import io.github.pickleflow.gherkin.annotation.api.Meta;
import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DefaultConverter;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Glue;
import io.github.pickleflow.glue.annotation.api.Observer;
import io.github.pickleflow.glue.annotation.api.ParameterType;
import io.github.pickleflow.glue.annotation.api.Step;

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
    private static final String PARAMETER_TYPE = ParameterType.class.getName();
    private static final String AROUND = Around.class.getName();
    private static final String AROUND_LIST = Around.List.class.getCanonicalName();
    private static final Set<String> ARGUMENT_CONVERTERS = Set.of(
            DataTableType.class.getName(),
            DocStringType.class.getName(),
            DefaultConverter.class.getName());
    private static final Set<String> GLUE_METHOD_ANNOTATIONS = Set.of(
            STEP,
            STEP_LIST,
            AROUND,
            Observer.class.getName(),
            PARAMETER_TYPE,
            DataTableType.class.getName(),
            DocStringType.class.getName(),
            DefaultConverter.class.getName());

    private JavaGlueDeclarations() {}

    /**
     * @param method a method
     * @return whether it defines steps: an annotation of it is {@code @Step}, {@code @Step.List}, or composed with
     *         {@code @Step}
     */
    static boolean isStepDefinition(PsiMethod method) {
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
     * @return whether it converts steps' tables or DocStrings of a type: it is annotated with {@code @DataTableType} or
     *         {@code @DocStringType}; the default converter, which also converts values, is not
     */
    static boolean isTableOrDocStringConverter(PsiMethod method) {
        return method.hasAnnotation(DataTableType.class.getName()) || method.hasAnnotation(DocStringType.class.getName());
    }

    /**
     * @param method a method
     * @return whether it is a hook: an annotation of it is {@code @Around}, {@code @Around.List}, or composed with
     *         {@code @Around}
     */
    static boolean isHook(PsiMethod method) {
        for (PsiAnnotation annotation : method.getAnnotations()) {
            if (AROUND_LIST.equals(annotation.getQualifiedName())) {
                return true;
            }
            PsiClass type = annotation.resolveAnnotationType();
            if (type != null && isOrComposes(type, AROUND, new HashSet<>())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param method a method
     * @return whether it declares a parameter type: it is annotated with {@code @ParameterType}
     */
    static boolean isParameterType(PsiMethod method) {
        return method.hasAnnotation(PARAMETER_TYPE);
    }

    /**
     * @param method a method
     * @return whether it converts steps' tables or DocStrings: it is annotated with {@code @DataTableType},
     *         {@code @DocStringType} or {@code @DefaultConverter}
     */
    static boolean isArgumentConverter(PsiMethod method) {
        for (PsiAnnotation annotation : method.getAnnotations()) {
            if (ARGUMENT_CONVERTERS.contains(annotation.getQualifiedName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param element an element
     * @return whether feature files may refer to it: a step definition, a parameter type, a table or DocString
     *         converter, a {@code @Meta} type or one of its attributes, or an enum constant, which a tag may give
     */
    static boolean isReferencedByFeatures(PsiElement element) {
        if (element instanceof PsiMethod method) {
            return isStepDefinition(method) || isParameterType(method) || isArgumentConverter(method)
                    || isMetaAttribute(method);
        }
        // which enums attributes take is not known here, so any constant may be a tag's
        return element instanceof PsiEnumConstant
                || (element instanceof PsiClass psiClass && isMetaAnnotation(psiClass));
    }

    /**
     * @param method a method
     * @return whether it is glue the runtime calls: a step definition, a hook, or a converter
     */
    static boolean isGlueMethod(PsiMethod method) {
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
    static boolean isGlueClass(PsiClass psiClass) {
        if (isMetaAnnotation(psiClass) || psiClass.getAnnotation(GLUE) != null || givesContext(psiClass)) {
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
    static boolean isStepAnnotation(PsiClass annotationClass) {
        return isOrComposes(annotationClass, STEP, new HashSet<>());
    }

    /**
     * @param psiClass a class
     * @return whether it is a {@code @Meta} tag type: an annotation type that is {@code @Meta}, or composed with it
     */
    static boolean isMetaAnnotation(PsiClass psiClass) {
        return psiClass.isAnnotationType() && isOrComposes(psiClass, META, new HashSet<>());
    }

    /**
     * @param method a method
     * @return whether it is an attribute of a {@code @Meta} tag type
     */
    static boolean isMetaAttribute(PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        return owner != null && isMetaAnnotation(owner);
    }

    /**
     * Whether {@code psiClass} gives scenarios their context: a class, not an annotation type, configured by
     * {@code @ConfiguredBy}, written directly, repeated, or through an annotation carrying it, such as
     * {@code @SpringScenarios}. Its scenarios use it, steps or none.
     */
    private static boolean givesContext(PsiClass psiClass) {
        if (psiClass.isAnnotationType()) {
            return false;
        }
        for (PsiAnnotation annotation : psiClass.getAnnotations()) {
            String name = annotation.getQualifiedName();
            if (JavaPsiConfigurerReader.CONFIGURED_BY.equals(name)
                    || (JavaPsiConfigurerReader.CONFIGURED_BY + ".List").equals(name)) {
                return true;
            }
            PsiClass annotationType = annotation.resolveAnnotationType();
            if (annotationType != null
                    && isOrComposes(annotationType, JavaPsiConfigurerReader.CONFIGURED_BY, new HashSet<>())) {
                return true;
            }
        }
        return false;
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
