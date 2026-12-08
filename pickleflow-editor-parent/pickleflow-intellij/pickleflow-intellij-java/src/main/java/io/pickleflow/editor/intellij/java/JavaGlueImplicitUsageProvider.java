package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.daemon.ImplicitUsageProvider;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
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
 * Suppresses unused-symbol warnings for PickleFlow glue classes, step/hook/converter methods, and {@code @Meta}
 * tag annotations and attributes.
 */
public final class JavaGlueImplicitUsageProvider implements ImplicitUsageProvider {

    private static final Set<String> DIRECT_METHOD_ANNOTATIONS = Set.of(
            Step.class.getName(),
            Step.List.class.getCanonicalName(),
            Around.class.getName(),
            Observer.class.getName(),
            ParameterType.class.getName(),
            DataTableType.class.getName(),
            DocStringType.class.getName(),
            DefaultConverter.class.getName()
    );

    private static final String STEP = Step.class.getName();
    private static final String META = Meta.class.getName();
    private static final String GLUE = Glue.class.getName();

    @Override
    public boolean isImplicitUsage(@NotNull PsiElement element) {
        if (element instanceof PsiMethod method) {
            return isGlueMethod(method) || isMetaAttribute(method);
        }
        if (element instanceof PsiClass psiClass) {
            return isGlueOrMetaClass(psiClass);
        }
        return false;
    }

    @Override
    public boolean isImplicitRead(@NotNull PsiElement element) {
        return false;
    }

    @Override
    public boolean isImplicitWrite(@NotNull PsiElement element) {
        return false;
    }

    static boolean isStepAnnotation(@NotNull PsiClass annotationClass) {
        return hasMetaAnnotation(annotationClass, STEP, new HashSet<>());
    }

    static boolean isMetaAnnotation(@NotNull PsiClass annotationClass) {
        return annotationClass.isAnnotationType() && hasMetaAnnotation(annotationClass, META, new HashSet<>());
    }

    private static boolean isGlueMethod(PsiMethod method) {
        for (PsiAnnotation annotation : method.getAnnotations()) {
            String fqn = annotation.getQualifiedName();
            if (fqn == null) {
                continue;
            }
            if (DIRECT_METHOD_ANNOTATIONS.contains(fqn)) {
                return true;
            }
            PsiClass resolved = annotation.resolveAnnotationType();
            if (resolved != null && hasMetaAnnotation(resolved, STEP, new HashSet<>())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMetaAttribute(PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        return owner != null && isMetaAnnotation(owner);
    }

    private static boolean isGlueOrMetaClass(PsiClass psiClass) {
        if (isMetaAnnotation(psiClass)) {
            return true;
        }
        if (psiClass.getAnnotation(GLUE) != null) {
            return true;
        }
        for (PsiMethod method : psiClass.getMethods()) {
            if (isGlueMethod(method)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMetaAnnotation(PsiClass annotationClass, String targetFqn, Set<String> visiting) {
        String fqn = annotationClass.getQualifiedName();
        if (fqn != null) {
            if (fqn.equals(targetFqn)) {
                return true;
            }
            if (!visiting.add(fqn)) {
                return false;
            }
        }
        for (PsiAnnotation ann : annotationClass.getAnnotations()) {
            String annFqn = ann.getQualifiedName();
            if (annFqn == null) {
                continue;
            }
            if (annFqn.equals(targetFqn)) {
                return true;
            }
            if (annFqn.startsWith("java.lang.annotation.")) {
                continue;
            }
            PsiClass meta = ann.resolveAnnotationType();
            if (meta != null && hasMetaAnnotation(meta, targetFqn, visiting)) {
                return true;
            }
        }
        return false;
    }
}
