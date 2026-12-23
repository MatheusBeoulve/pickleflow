package io.github.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiAnnotationMethod;
import com.intellij.psi.PsiArrayInitializerMemberValue;
import com.intellij.psi.PsiArrayType;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassObjectAccessExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiCompiledElement;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiLanguageInjectionHost;
import com.intellij.psi.PsiLiteral;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.PsiPrimitiveType;
import com.intellij.psi.PsiReference;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypeParameter;
import com.intellij.psi.PsiTypes;
import com.intellij.psi.PsiWildcardType;
import com.intellij.psi.util.ClassUtil;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.rules.JvmTypes;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UCallExpression;
import org.jetbrains.uast.UClassLiteralExpression;
import org.jetbrains.uast.UEnumConstant;
import org.jetbrains.uast.UExpression;
import org.jetbrains.uast.UNamedExpression;
import org.jetbrains.uast.UReferenceExpression;
import org.jetbrains.uast.UastCallKind;
import org.jetbrains.uast.UastContextKt;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads annotation attributes, constant values, class literals, enum constants, nested annotations, and arrays across
 * JVM languages: through UAST for source elements (Java, Kotlin, Groovy) and directly through Java PSI for compiled
 * library elements.
 */
final class UastAnnotationReader {

    private static final String OBJECT = "java.lang.Object";

    private UastAnnotationReader() {}

    /** A string literal written in an annotation: its evaluated value and its physical source element. */
    record StringLiteral(String value, PsiElement source) {}

    /**
     * Evaluates an annotation attribute value.
     *
     * @param written    the value as written
     * @param expected   the attribute's expected type, or {@code null} when unknown
     * @param eval       Java PSI constant evaluation helper (used for compiled elements and fallback)
     * @param unresolved sentinel to return when an element cannot be evaluated, or {@code null} to omit/return null
     * @return the evaluated plain value ({@link String}, boxed primitive, enum name, {@link JvmType},
     *         {@link PsiAnnotation}, {@link List}), or {@code unresolved}
     */
    static @Nullable Object evaluate(@Nullable PsiAnnotationMemberValue written,
                                     @Nullable PsiType expected,
                                     PsiConstantEvaluationHelper eval,
                                     @Nullable Object unresolved) {
        if (expected instanceof PsiArrayType array) {
            PsiType component = array.getComponentType();
            if (written instanceof PsiArrayInitializerMemberValue initializer) {
                return evaluateArray(initializer.getInitializers(), component, eval, unresolved);
            }
            if (written != null && !(written instanceof PsiCompiledElement)
                    && UastContextKt.toUElement(written, UExpression.class) instanceof UCallExpression call
                    && isArrayLiteral(call)) {
                return evaluateUArray(call.getValueArguments(), component, unresolved);
            }
            Object single = evaluate(written, component, eval, unresolved);
            if (single == null) {
                return null;
            }
            return single instanceof List<?> ? single : List.of(single);
        }
        if (written == null) {
            return unresolved;
        }
        if (written instanceof PsiArrayInitializerMemberValue initializer) {
            return evaluateArray(initializer.getInitializers(), null, eval, unresolved);
        }
        if (written instanceof PsiAnnotation nested) {
            return nested;
        }
        if (written instanceof PsiClassObjectAccessExpression classLiteral) {
            return jvmType(classLiteral.getOperand().getType());
        }
        if (!(written instanceof PsiCompiledElement)) {
            UExpression uExpression = UastContextKt.toUElement(written, UExpression.class);
            if (uExpression != null) {
                Object uast = evaluateUExpression(uExpression, expected, unresolved);
                if (uast != null) {
                    return uast;
                }
            }
            PsiElement source = written.getNavigationElement();
            if (source != null && !source.equals(written)) {
                UExpression sourceExpr = UastContextKt.toUElement(source, UExpression.class);
                if (sourceExpr != null) {
                    Object uast = evaluateUExpression(sourceExpr, expected, unresolved);
                    if (uast != null) {
                        return uast;
                    }
                }
            }
        }
        Object psi = evaluatePsiFallback(written, expected, eval);
        return psi != null ? psi : unresolved;
    }

    /** Convenience overload returning {@code null} for unresolved values. */
    static @Nullable Object evaluate(@Nullable PsiAnnotationMemberValue written,
                                     PsiConstantEvaluationHelper eval) {
        return evaluate(written, null, eval, null);
    }

    private static List<Object> evaluateArray(PsiAnnotationMemberValue[] items,
                                              @Nullable PsiType component,
                                              PsiConstantEvaluationHelper eval,
                                              @Nullable Object unresolved) {
        List<Object> result = new ArrayList<>(items.length);
        for (PsiAnnotationMemberValue item : items) {
            Object evaluated = evaluate(item, component, eval, unresolved);
            if (evaluated != null) {
                result.add(evaluated);
            }
        }
        return result;
    }

    private static List<Object> evaluateUArray(List<UExpression> items,
                                               @Nullable PsiType component,
                                               @Nullable Object unresolved) {
        List<Object> result = new ArrayList<>(items.size());
        for (UExpression item : items) {
            Object evaluated = evaluateUExpression(item, component, unresolved);
            if (evaluated != null) {
                result.add(evaluated);
            } else if (unresolved != null) {
                result.add(unresolved);
            }
        }
        return result;
    }

    private static @Nullable Object evaluateUExpression(UExpression expression,
                                                        @Nullable PsiType expected,
                                                        @Nullable Object unresolved) {
        if (expression instanceof UCallExpression call && isArrayLiteral(call)) {
            PsiType component = expected instanceof PsiArrayType array ? array.getComponentType() : null;
            return evaluateUArray(call.getValueArguments(), component, unresolved);
        }
        if (expression instanceof UAnnotation nested) {
            return nested.getJavaPsi();
        }
        if (expression instanceof UClassLiteralExpression classLiteral) {
            PsiType type = classLiteral.getType();
            return type != null ? jvmType(type) : null;
        }
        PsiElement source = expression.getSourcePsi();
        if (source instanceof PsiLiteral || source instanceof PsiLanguageInjectionHost) {
            return coerce(plain(expression.evaluate()), expected);
        }
        if (expression instanceof UReferenceExpression reference) {
            PsiElement target = reference.resolve();
            if (target instanceof PsiEnumConstant constant) {
                return constant.getName();
            }
            if (target != null && UastContextKt.toUElement(target) instanceof UEnumConstant constant) {
                return constant.getName();
            }
            if (target instanceof PsiClass type && expected != null && isClassType(expected)) {
                return JvmTypes.classType(classId(type), List.of());
            }
        }
        return coerce(plain(expression.evaluate()), expected);
    }

    private static @Nullable Object evaluatePsiFallback(PsiAnnotationMemberValue written,
                                                        @Nullable PsiType expected,
                                                        PsiConstantEvaluationHelper eval) {
        // a string names no constant, field or class; its references are what editors contribute to its text
        PsiElement target = written instanceof PsiLiteral || written instanceof PsiLanguageInjectionHost
                ? null
                : resolveReference(written);
        if (target instanceof PsiEnumConstant constant) {
            return constant.getName();
        }
        if (target instanceof PsiClass type && expected != null && isClassType(expected)) {
            // a class literal as Groovy writes it, by the class's name alone
            return JvmTypes.classType(classId(type), List.of());
        }
        Object constant = plain(eval.computeConstantExpression(written, false));
        if (constant == null && target instanceof PsiField field && field.hasModifierProperty(PsiModifier.FINAL)) {
            constant = plain(field.computeConstantValue());
        }
        return coerce(constant, expected);
    }

    private static boolean isArrayLiteral(UCallExpression call) {
        return UastCallKind.NESTED_ARRAY_INITIALIZER.equals(call.getKind())
                || "arrayOf".equals(call.getMethodName());
    }

    /**
     * Reads all declared and explicit attribute values of {@code usage}, merging explicit attributes over any defaults
     * on its annotation type. Unresolved values are omitted.
     */
    static Map<String, Object> readAnnotationAttributes(PsiAnnotation usage, PsiConstantEvaluationHelper eval) {
        Map<String, Object> values = defaultValues(usage.resolveAnnotationType(), eval);
        values.putAll(explicitValues(usage, eval, null));
        return values;
    }

    private static Map<String, Object> defaultValues(@Nullable PsiClass annClass, PsiConstantEvaluationHelper eval) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        if (annClass == null) {
            return defaults;
        }
        for (PsiMethod method : annClass.getMethods()) {
            if (method instanceof PsiAnnotationMethod annMethod && !method.hasModifierProperty(PsiModifier.STATIC)) {
                Object def = evaluate(annMethod.getDefaultValue(), annMethod.getReturnType(), eval, null);
                if (def != null) {
                    defaults.put(method.getName(), def);
                }
            }
        }
        return defaults;
    }

    /**
     * Reads the attributes explicitly written on {@code usage}, keyed by attribute name ({@code value} for shorthand).
     */
    static Map<String, Object> explicitValues(PsiAnnotation usage,
                                              PsiConstantEvaluationHelper eval,
                                              @Nullable Object unresolved) {
        Map<String, Object> explicit = new LinkedHashMap<>();
        PsiClass type = usage.resolveAnnotationType();
        for (PsiNameValuePair pair : usage.getParameterList().getAttributes()) {
            String name = pair.getName() != null ? pair.getName() : "value";
            PsiAnnotationMemberValue written = usage.findDeclaredAttributeValue(pair.getName());
            if (written == null) {
                written = pair.getValue();
            }
            Object evaluated = evaluate(written, attributeType(type, name), eval, unresolved);
            if (evaluated != null) {
                explicit.put(name, evaluated);
            }
        }
        return explicit;
    }

    /**
     * Reads all string literals written for attribute {@code name} of {@code annotation} (single string or array).
     */
    static List<StringLiteral> strings(UAnnotation annotation, String name) {
        List<StringLiteral> found = new ArrayList<>();
        for (UNamedExpression attribute : annotation.getAttributeValues()) {
            String attributeName = attribute.getName() != null ? attribute.getName() : "value";
            if (attributeName.equals(name)) {
                collectStrings(attribute.getExpression(), found);
            }
        }
        return found;
    }

    private static void collectStrings(UExpression expression, List<StringLiteral> found) {
        if (expression instanceof UCallExpression call && isArrayLiteral(call)) {
            for (UExpression item : call.getValueArguments()) {
                collectStrings(item, found);
            }
            return;
        }
        PsiElement source = expression.getSourcePsi();
        if (expression.evaluate() instanceof String value && source != null) {
            found.add(new StringLiteral(value, source));
        }
    }

    /**
     * Evaluates a single {@link UExpression} as a constant string, enum name, or {@code null}.
     */
    static @Nullable Object evaluate(UExpression expression) {
        return evaluateUExpression(expression, null, null);
    }

    /**
     * Resolves a {@code Class<?>} literal written in attribute {@code name} of {@code annotation}.
     */
    static @Nullable PsiClass classLiteral(UAnnotation annotation, String name) {
        UExpression value = annotation.findAttributeValue(name);
        if (value instanceof UClassLiteralExpression literal) {
            PsiType type = literal.getType();
            return type instanceof PsiClassType classType ? classType.resolve() : null;
        }
        if (value != null && value.getSourcePsi() instanceof PsiClassObjectAccessExpression access) {
            return access.getOperand().getType() instanceof PsiClassType classType ? classType.resolve() : null;
        }
        return null;
    }

    /**
     * Resolves a {@code Class<?>} literal written in attribute {@code name} of {@code annotation}, through UAST when
     * it is a source annotation.
     */
    static @Nullable PsiClass classLiteral(PsiAnnotation annotation, String name) {
        if (!(annotation instanceof PsiCompiledElement)) {
            UAnnotation uAnnotation = UastContextKt.toUElement(annotation, UAnnotation.class);
            if (uAnnotation != null) {
                PsiClass resolved = classLiteral(uAnnotation, name);
                if (resolved != null) {
                    return resolved;
                }
            }
        }
        return annotation.findAttributeValue(name) instanceof PsiClassObjectAccessExpression literal
                && literal.getOperand().getType() instanceof PsiClassType type ? type.resolve() : null;
    }

    /**
     * Returns the nested {@link UAnnotation}s written in attribute {@code name} of {@code annotation}.
     */
    static List<UAnnotation> repeated(UAnnotation annotation, String name) {
        UExpression value = annotation.findDeclaredAttributeValue(name);
        if (value == null) {
            return List.of();
        }
        if (value instanceof UAnnotation single) {
            return List.of(single);
        }
        if (value instanceof UCallExpression call && isArrayLiteral(call)) {
            List<UAnnotation> items = new ArrayList<>();
            for (UExpression arg : call.getValueArguments()) {
                if (arg instanceof UAnnotation nested) {
                    items.add(nested);
                }
            }
            return items;
        }
        return List.of();
    }

    /**
     * Returns the nested {@link PsiAnnotation}s held by a container annotation's {@code value} attribute.
     */
    static List<PsiAnnotation> repeatedAnnotations(PsiAnnotation usage, PsiConstantEvaluationHelper eval) {
        Object value = evaluate(usage.findAttributeValue("value"), eval);
        if (value instanceof List<?> nestedList) {
            List<PsiAnnotation> nested = new ArrayList<>(nestedList.size());
            for (Object item : nestedList) {
                if (item instanceof PsiAnnotation nestedAnn) {
                    nested.add(nestedAnn);
                }
            }
            return nested;
        }
        if (value instanceof PsiAnnotation single) {
            return List.of(single);
        }
        return List.of();
    }

    /**
     * Converts an evaluated attribute value into a plain tag model value ({@link String}, {@link Number},
     * {@link Boolean}, {@link Character}, {@link List}, or nested {@code Map}).
     */
    static @Nullable Object plainValue(@Nullable Object evaluated,
                                       @Nullable PsiType expectedType,
                                       PsiConstantEvaluationHelper eval) {
        if (evaluated == null) {
            return null;
        }
        if (expectedType instanceof PsiArrayType arrayType) {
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
        if (evaluated instanceof JvmType jvmType) {
            return jvmType.name();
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
        Object coerced = coerce(evaluated, expectedType);
        if (coerced instanceof Number || coerced instanceof Boolean
                || coerced instanceof String || coerced instanceof Character) {
            return coerced;
        }
        return null;
    }

    private static Map<String, Object> plainAnnotationMap(PsiAnnotation nested, PsiConstantEvaluationHelper eval) {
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

    /**
     * Converts a {@link PsiType} into a {@link JvmType}, stripping type annotations.
     */
    static JvmType jvmType(PsiType type) {
        if (type instanceof PsiPrimitiveType primitive) {
            return JvmTypes.primitive(primitive.getName());
        }
        if (type instanceof PsiArrayType array) {
            return JvmTypes.arrayOf(jvmType(array.getComponentType()));
        }
        if (type instanceof PsiWildcardType wildcard) {
            PsiType bound = wildcard.getBound();
            if (bound == null || (wildcard.isExtends() && bound.equalsToText(OBJECT))) {
                return new JvmType(JvmType.Kind.WILDCARD, "?", List.of(), null);
            }
            return new JvmType(JvmType.Kind.WILDCARD, wildcard.isSuper() ? "? super" : "? extends",
                    List.of(jvmType(bound)), null);
        }
        if (type instanceof PsiClassType classType) {
            PsiClass resolvedType = classType.resolve();
            if (resolvedType instanceof PsiTypeParameter variable) {
                String name = variable.getName();
                List<JvmType> bounds = new ArrayList<>();
                for (PsiClassType bound : variable.getExtendsListTypes()) {
                    bounds.add(jvmType(bound));
                }
                if (bounds.isEmpty()) {
                    bounds.add(JvmTypes.classType(OBJECT, List.of()));
                }
                return new JvmType(JvmType.Kind.TYPE_VARIABLE, name != null ? name : "", bounds, null);
            }
            if (resolvedType == null) {
                return new JvmType(JvmType.Kind.UNRESOLVED, classType.getCanonicalText(), List.of(), null);
            }
            List<JvmType> arguments = new ArrayList<>();
            for (PsiType argument : classType.getParameters()) {
                arguments.add(jvmType(argument));
            }
            return JvmTypes.classType(classId(resolvedType), arguments);
        }
        return new JvmType(JvmType.Kind.UNRESOLVED, type.getCanonicalText(), List.of(), null);
    }

    /** @return the JVM binary name of {@code psiClass} */
    static String classId(PsiClass psiClass) {
        String jvm = ClassUtil.getJVMClassName(psiClass);
        if (jvm != null) {
            return jvm;
        }
        String qname = psiClass.getQualifiedName();
        if (qname != null) {
            return qname;
        }
        String name = psiClass.getName();
        return name != null ? name : "";
    }

    static String stringOrEmpty(@Nullable Object value) {
        return value instanceof String s ? s : "";
    }

    static @Nullable PsiMethod attributeMethod(@Nullable PsiClass type, String name) {
        if (type == null) {
            return null;
        }
        for (PsiMethod method : type.findMethodsByName(name, false)) {
            if (method.getParameterList().isEmpty() && !method.hasModifierProperty(PsiModifier.STATIC)) {
                return method;
            }
        }
        return null;
    }

    static @Nullable PsiType attributeType(@Nullable PsiClass type, String name) {
        PsiMethod method = attributeMethod(type, name);
        return method != null ? method.getReturnType() : null;
    }

    private static @Nullable Object plain(@Nullable Object constant) {
        return constant instanceof String || constant instanceof Number || constant instanceof Boolean
                || constant instanceof Character ? constant : null;
    }

    private static @Nullable PsiElement resolveReference(PsiElement element) {
        if (element instanceof PsiReference reference) {
            return reference.resolve();
        }
        PsiReference reference = element.getReference();
        return reference != null ? reference.resolve() : null;
    }

    private static boolean isClassType(PsiType type) {
        return type instanceof PsiClassType classType && classType.rawType().equalsToText("java.lang.Class");
    }

    private static @Nullable Object coerce(@Nullable Object constant, @Nullable PsiType expected) {
        if (constant instanceof Number number && expected != null) {
            if (PsiTypes.byteType().equals(expected)) {
                return number.byteValue();
            }
            if (PsiTypes.shortType().equals(expected)) {
                return number.shortValue();
            }
            if (PsiTypes.intType().equals(expected)) {
                return number.intValue();
            }
            if (PsiTypes.longType().equals(expected)) {
                return number.longValue();
            }
            if (PsiTypes.floatType().equals(expected)) {
                return number.floatValue();
            }
            if (PsiTypes.doubleType().equals(expected)) {
                return number.doubleValue();
            }
        }
        return constant;
    }
}
