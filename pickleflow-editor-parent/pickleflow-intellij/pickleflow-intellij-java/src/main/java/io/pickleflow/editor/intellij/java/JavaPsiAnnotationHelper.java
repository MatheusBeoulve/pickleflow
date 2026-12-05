package io.pickleflow.editor.intellij.java;

import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiAnnotationMethod;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiReferenceExpression;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared utilities for extracting constant values, arrays, enums, and {@code @AliasFor} overrides from IntelliJ
 * {@link PsiAnnotation} elements without requiring compiled classes.
 */
final class JavaPsiAnnotationHelper {

    static final String ALIAS_FOR = "io.pickleflow.annotation.api.AliasFor";
    static final String DEPRECATED = "java.lang.Deprecated";

    private JavaPsiAnnotationHelper() {}

    static @Nullable String asString(@Nullable Object value) {
        return value instanceof String s ? s : null;
    }

    static String stringOrEmpty(@Nullable Object value) {
        return value instanceof String s ? s : "";
    }

    static boolean asBoolean(@Nullable Object value, boolean defaultValue) {
        return value instanceof Boolean b ? b : defaultValue;
    }

    static int asInt(@Nullable Object value, int defaultValue) {
        return value instanceof Number n ? n.intValue() : defaultValue;
    }

    static List<String> asStringList(@Nullable Object value) {
        if (value instanceof List<?> list) {
            List<String> out = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item instanceof String s) {
                    out.add(s);
                }
            }
            return out;
        }
        if (value instanceof String s) {
            return List.of(s);
        }
        return List.of();
    }

    static @Nullable Object evaluate(@Nullable PsiAnnotationMemberValue raw,
                                     @NotNull PsiConstantEvaluationHelper eval) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof PsiArrayInitializerMemberValue array) {
            PsiAnnotationMemberValue[] initializers = array.getInitializers();
            List<Object> items = new ArrayList<>(initializers.length);
            for (PsiAnnotationMemberValue item : initializers) {
                Object evaluated = evaluate(item, eval);
                if (evaluated != null) {
                    items.add(evaluated);
                }
            }
            return items;
        }
        if (raw instanceof PsiReferenceExpression ref) {
            PsiElement resolved = ref.resolve();
            if (resolved instanceof PsiEnumConstant enumConstant) {
                return enumConstant.getName();
            }
            Object constant = eval.computeConstantExpression(ref, false);
            if (constant != null) {
                return constant;
            }
            String refName = ref.getReferenceName();
            return refName;
        }
        if (raw instanceof PsiClassObjectAccessExpression classAccess) {
            return classAccess.getOperand().getType().getCanonicalText();
        }
        if (raw instanceof PsiExpression expr) {
            Object constant = eval.computeConstantExpression(expr, false);
            if (constant != null) {
                return constant;
            }
        }
        if (raw instanceof PsiAnnotation nested) {
            return nested;
        }
        return null;
    }

    /**
     * Reads all declared or explicitly written attribute values of {@code usage}, merging explicit attributes from
     * {@code usage} over any defaults on its annotation type.
     */
    static Map<String, Object> readAnnotationAttributes(@NotNull PsiAnnotation usage,
                                                        @NotNull PsiConstantEvaluationHelper eval) {
        Map<String, Object> values = new LinkedHashMap<>();
        PsiClass annClass = usage.resolveAnnotationType();
        if (annClass != null) {
            for (PsiMethod method : annClass.getMethods()) {
                if (method instanceof PsiAnnotationMethod annMethod
                        && !method.hasModifierProperty(PsiModifier.STATIC)) {
                    Object def = evaluate(annMethod.getDefaultValue(), eval);
                    if (def != null) {
                        values.put(method.getName(), def);
                    }
                }
            }
        }
        for (var attr : usage.getParameterList().getAttributes()) {
            String name = attr.getName() != null ? attr.getName() : "value";
            Object evaluated = evaluate(usage.findDeclaredAttributeValue(attr.getName()), eval);
            if (evaluated != null) {
                values.put(name, evaluated);
            }
        }
        return values;
    }

    /**
     * Applies {@code @AliasFor(annotation = targetFqn)} attribute overrides declared on {@code usage}'s annotation type
     * onto {@code targetValues}.
     */
    static void applyAliasForOverrides(@NotNull PsiAnnotation usage,
                                       @NotNull String targetFqn,
                                       @NotNull Map<String, Object> targetValues,
                                       @NotNull PsiConstantEvaluationHelper eval) {
        PsiClass annClass = usage.resolveAnnotationType();
        if (annClass == null) {
            return;
        }
        Map<String, Object> carrierValues = readAnnotationAttributes(usage, eval);
        for (PsiMethod method : annClass.getMethods()) {
            if (!(method instanceof PsiAnnotationMethod)) {
                continue;
            }
            PsiAnnotation aliasFor = method.getAnnotation(ALIAS_FOR);
            if (aliasFor == null) {
                continue;
            }
            Object targetAnn = evaluate(aliasFor.findAttributeValue("annotation"), eval);
            if (!(targetAnn instanceof String annName) || !annName.equals(targetFqn)) {
                continue;
            }
            Object explicitAttr = evaluate(aliasFor.findAttributeValue("attribute"), eval);
            if (!(explicitAttr instanceof String a) || a.isEmpty()) {
                explicitAttr = evaluate(aliasFor.findAttributeValue("value"), eval);
            }
            String targetAttr = explicitAttr instanceof String s && !s.isEmpty() ? s : method.getName();
            if (carrierValues.containsKey(method.getName())) {
                targetValues.put(targetAttr, carrierValues.get(method.getName()));
            }
        }
    }

    static @Nullable PsiClass resolveClass(@NotNull JavaPsiFacade facade,
                                           @NotNull String fqn,
                                           @NotNull com.intellij.psi.search.GlobalSearchScope scope) {
        return facade.findClass(fqn, scope);
    }
}
