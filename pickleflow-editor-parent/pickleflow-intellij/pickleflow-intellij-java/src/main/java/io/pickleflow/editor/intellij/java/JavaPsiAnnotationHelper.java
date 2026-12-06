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
import com.intellij.psi.PsiType;
import com.intellij.psi.util.ClassUtil;
import com.intellij.psi.util.PsiUtil;
import io.pickleflow.annotation.api.AliasFor;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Shared utilities for extracting constant values, arrays, enums, and {@code @AliasFor} overrides from IntelliJ
 * {@link PsiAnnotation} elements without requiring compiled classes.
 */
final class JavaPsiAnnotationHelper {

    static final String ALIAS_FOR = AliasFor.class.getName();
    static final String DEPRECATED = Deprecated.class.getName();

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
            PsiType operandType = classAccess.getOperand().getType();
            PsiClass resolved = PsiUtil.resolveClassInClassTypeOnly(operandType);
            if (resolved != null) {
                String jvm = ClassUtil.getJVMClassName(resolved);
                if (jvm != null) {
                    return jvm;
                }
                String qname = resolved.getQualifiedName();
                if (qname != null) {
                    return qname;
                }
            }
            return operandType.getCanonicalText();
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
     * onto {@code targetValues}, preserving inherited values when an alias attribute is left at its default (matching
     * {@code AnnotationSupport} and {@code ClassFileTagTypes}).
     */
    static void applyAliasForOverrides(@NotNull PsiAnnotation usage,
                                       @NotNull String targetFqn,
                                       @NotNull Map<String, Object> targetValues,
                                       @NotNull PsiConstantEvaluationHelper eval) {
        PsiClass annClass = usage.resolveAnnotationType();
        if (annClass == null) {
            return;
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        for (PsiMethod method : annClass.getMethods()) {
            if (method instanceof PsiAnnotationMethod annMethod
                    && !method.hasModifierProperty(PsiModifier.STATIC)) {
                Object def = evaluate(annMethod.getDefaultValue(), eval);
                if (def != null) {
                    defaults.put(method.getName(), def);
                }
            }
        }
        Map<String, Object> explicit = new LinkedHashMap<>();
        for (var attr : usage.getParameterList().getAttributes()) {
            String name = attr.getName() != null ? attr.getName() : "value";
            Object evaluated = evaluate(usage.findDeclaredAttributeValue(attr.getName()), eval);
            if (evaluated != null) {
                explicit.put(name, evaluated);
            }
        }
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
            String targetAttr = explicitAttr instanceof String s && !s.isEmpty() ? s : method.getName();
            String attrName = method.getName();
            if (!explicit.containsKey(attrName)) {
                continue;
            }
            Object given = explicit.get(attrName);
            boolean hasDefault = defaults.containsKey(attrName);
            if (!hasDefault || !Objects.deepEquals(given, defaults.get(attrName))) {
                targetValues.put(targetAttr, given);
            }
        }
    }

    static @Nullable Map<String, Object> plainAnnotationMap(@NotNull PsiAnnotation nested,
                                                              @NotNull PsiConstantEvaluationHelper eval) {
        Map<String, Object> attrs = readAnnotationAttributes(nested, eval);
        Map<String, PsiType> types = annotationAttributeTypes(nested.resolveAnnotationType());
        List<Map.Entry<String, Object>> entries = new ArrayList<>(attrs.entrySet());
        entries.sort(Map.Entry.comparingByKey());
        Map<String, Object> out = new LinkedHashMap<>(entries.size());
        for (Map.Entry<String, Object> entry : entries) {
            Object converted = plainValue(entry.getValue(), types.get(entry.getKey()), eval);
            if (converted != null) {
                out.put(entry.getKey(), converted);
            }
        }
        return out;
    }

    static @Nullable Object plainValue(@Nullable Object evaluated,
                                       @Nullable PsiType expectedType,
                                       @NotNull PsiConstantEvaluationHelper eval) {
        if (evaluated == null) {
            return null;
        }
        if (expectedType instanceof com.intellij.psi.PsiArrayType arrayType) {
            PsiType component = arrayType.getComponentType();
            if (evaluated instanceof List<?> list) {
                List<Object> items = new ArrayList<>(list.size());
                for (Object item : list) {
                    Object converted = plainValue(item, component, eval);
                    if (converted != null) {
                        items.add(converted);
                    }
                }
                return List.copyOf(items);
            }
            Object single = plainValue(evaluated, component, eval);
            return single != null ? List.of(single) : null;
        }
        if (evaluated instanceof PsiAnnotation nested) {
            return plainAnnotationMap(nested, eval);
        }
        if (evaluated instanceof List<?> list) {
            List<Object> items = new ArrayList<>(list.size());
            for (Object item : list) {
                Object converted = plainValue(item, null, eval);
                if (converted != null) {
                    items.add(converted);
                }
            }
            return List.copyOf(items);
        }
        if (evaluated instanceof Number number && expectedType != null) {
            if (com.intellij.psi.PsiTypes.byteType().equals(expectedType)) {
                return number.byteValue();
            }
            if (com.intellij.psi.PsiTypes.shortType().equals(expectedType)) {
                return number.shortValue();
            }
            if (com.intellij.psi.PsiTypes.intType().equals(expectedType)) {
                return number.intValue();
            }
            if (com.intellij.psi.PsiTypes.longType().equals(expectedType)) {
                return number.longValue();
            }
            if (com.intellij.psi.PsiTypes.floatType().equals(expectedType)) {
                return number.floatValue();
            }
            if (com.intellij.psi.PsiTypes.doubleType().equals(expectedType)) {
                return number.doubleValue();
            }
        }
        if (evaluated instanceof Number || evaluated instanceof Boolean
                || evaluated instanceof String || evaluated instanceof Character) {
            return evaluated;
        }
        return null;
    }

    private static Map<String, PsiType> annotationAttributeTypes(@Nullable PsiClass annClass) {
        if (annClass == null) {
            return Map.of();
        }
        Map<String, PsiType> types = new LinkedHashMap<>();
        for (PsiMethod method : annClass.getMethods()) {
            if (method instanceof PsiAnnotationMethod && !method.hasModifierProperty(PsiModifier.STATIC)) {
                PsiType ret = method.getReturnType();
                if (ret != null) {
                    types.put(method.getName(), ret);
                }
            }
        }
        return types;
    }

    static @Nullable PsiClass resolveClass(@NotNull JavaPsiFacade facade,
                                           @NotNull String fqn,
                                           @NotNull com.intellij.psi.search.GlobalSearchScope scope) {
        return facade.findClass(fqn, scope);
    }
}
