package io.pickleflow.editor.intellij.java;

import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiAnnotationMethod;
import com.intellij.psi.PsiArrayType;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiEnumConstant;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypes;
import com.intellij.psi.util.ClassUtil;
import io.pickleflow.gherkin.model.annotation.AnnotationModel;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagTypeReader;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Thin IntelliJ PSI adapter implementing {@link TagTypeReader.TagAnnotationModel} over uncompiled Java sources and
 * library dependencies.
 */
final class JavaPsiAnnotationModel
        implements TagTypeReader.TagAnnotationModel<@NotNull PsiClass, @NotNull PsiAnnotation> {

    private final @NotNull PsiConstantEvaluationHelper eval;

    JavaPsiAnnotationModel(@NotNull PsiConstantEvaluationHelper eval) {
        this.eval = eval;
    }

    @Override
    public @NotNull String binaryName(@NotNull PsiClass type) {
        return classId(type);
    }

    @Override
    public @NotNull String simpleName(@NotNull PsiClass type) {
        String name = type.getName();
        return name != null ? name : "";
    }

    @Override
    public @NotNull List<PsiAnnotation> directAnnotations(@NotNull PsiClass type) {
        return List.of(type.getAnnotations());
    }

    @Override
    public @NotNull String annotationName(@NotNull PsiAnnotation usage) {
        PsiClass resolved = usage.resolveAnnotationType();
        if (resolved != null) {
            return binaryName(resolved);
        }
        String qname = usage.getQualifiedName();
        return qname != null ? qname : "";
    }

    @Override
    public @Nullable PsiClass annotationType(@NotNull PsiAnnotation usage) {
        return usage.resolveAnnotationType();
    }

    @Override
    public @NotNull Map<String, Object> annotationValues(@NotNull PsiAnnotation usage) {
        return JavaPsiAnnotationHelper.readAnnotationAttributes(usage, eval);
    }

    @Override
    public @NotNull List<AnnotationModel.Member> attributes(@NotNull PsiClass type) {
        List<PsiMethod> methods = new ArrayList<>();
        for (PsiMethod method : type.getMethods()) {
            if (method instanceof PsiAnnotationMethod
                    && !method.hasModifierProperty(PsiModifier.STATIC)
                    && method.getParameterList().isEmpty()) {
                methods.add(method);
            }
        }
        methods.sort(Comparator.comparing(PsiMethod::getName));
        String typeBinaryName = binaryName(type);
        String typeQName = type.getQualifiedName();
        List<AnnotationModel.Member> members = new ArrayList<>(methods.size());
        for (PsiMethod method : methods) {
            PsiAnnotationMethod annMethod = (PsiAnnotationMethod) method;
            PsiAnnotation aliasFor = annMethod.getAnnotation(JavaPsiAnnotationHelper.ALIAS_FOR);
            AnnotationModel.AliasMeta aliasMeta = null;
            if (aliasFor != null) {
                Object targetAnn = JavaPsiAnnotationHelper.evaluate(aliasFor.findAttributeValue("annotation"), eval);
                String targetAnnotation = targetAnn instanceof String s ? s : "";
                if ("Annotation".equals(targetAnnotation)
                        || (typeQName != null && typeQName.equals(targetAnnotation))) {
                    targetAnnotation = typeBinaryName;
                }
                Object targetAttrObj = JavaPsiAnnotationHelper.evaluate(
                        aliasFor.findAttributeValue("attribute"), eval);
                String targetAttribute = targetAttrObj instanceof String a ? a : "";
                aliasMeta = new AnnotationModel.AliasMeta(targetAnnotation, targetAttribute);
            }
            PsiAnnotationMemberValue defaultVal = annMethod.getDefaultValue();
            Object rawDefault = defaultVal != null ? JavaPsiAnnotationHelper.evaluate(defaultVal, eval) : null;
            members.add(new AnnotationModel.Member(
                    annMethod.getName(),
                    typeBinaryName + "." + annMethod.getName() + "()",
                    rawDefault,
                    rawDefault != null,
                    aliasMeta));
        }
        return members;
    }

    @Override
    public @Nullable Object plainValue(@Nullable Object rawValue) {
        return JavaPsiAnnotationHelper.plainValue(rawValue, null, eval);
    }

    @Override
    public @Nullable Object plainDefaultValue(@NotNull PsiClass type,
                                              AnnotationModel.@NotNull Member member,
                                              @NotNull AttributeType attributeType) {
        PsiAnnotationMethod method = findAttributeMethod(type, member.name());
        PsiType psiType = method != null ? method.getReturnType() : null;
        return JavaPsiAnnotationHelper.plainValue(member.rawDefaultValue(), psiType, eval);
    }

    @Override
    public @NotNull List<PsiAnnotation> repeatedAnnotations(@NotNull PsiAnnotation usage) {
        Object value = JavaPsiAnnotationHelper.evaluate(usage.findAttributeValue("value"), eval);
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

    @Override
    public @Nullable AttributeType attributeType(@NotNull PsiClass type,
                                                 AnnotationModel.@NotNull Member member,
                                                 @NotNull Function<@NotNull PsiClass, @Nullable TagType> nestedTagType) {
        PsiAnnotationMethod method = findAttributeMethod(type, member.name());
        return toAttributeType(method != null ? method.getReturnType() : null, nestedTagType);
    }

    static @NotNull String classId(@NotNull PsiClass psiClass) {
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

    private static @Nullable PsiAnnotationMethod findAttributeMethod(@NotNull PsiClass type, @NotNull String name) {
        for (PsiMethod method : type.getMethods()) {
            if (method instanceof PsiAnnotationMethod annMethod
                    && !method.hasModifierProperty(PsiModifier.STATIC)
                    && method.getParameterList().isEmpty()
                    && method.getName().equals(name)) {
                return annMethod;
            }
        }
        return null;
    }

    private @Nullable AttributeType toAttributeType(@Nullable PsiType psiType,
                                                    @NotNull Function<PsiClass, @Nullable TagType> nestedTagType) {
        if (psiType == null) {
            return null;
        }
        if (PsiTypes.booleanType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.BOOLEAN);
        }
        if (PsiTypes.charType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.CHAR);
        }
        if (PsiTypes.byteType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.BYTE);
        }
        if (PsiTypes.shortType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.SHORT);
        }
        if (PsiTypes.intType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.INT);
        }
        if (PsiTypes.longType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.LONG);
        }
        if (PsiTypes.floatType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.FLOAT);
        }
        if (PsiTypes.doubleType().equals(psiType)) {
            return AttributeType.of(AttributeType.Kind.DOUBLE);
        }
        if (psiType.equalsToText("java.lang.String") || psiType.equalsToText("String")) {
            return AttributeType.of(AttributeType.Kind.STRING);
        }
        if (psiType instanceof PsiArrayType arrayType) {
            AttributeType component = toAttributeType(arrayType.getComponentType(), nestedTagType);
            return component != null ? component.arrayOf() : null;
        }
        if (psiType instanceof PsiClassType classType) {
            PsiClass resolved = classType.resolve();
            if (resolved == null) {
                PsiClassType raw = classType.rawType();
                if (raw.equalsToText("java.lang.Class") || raw.equalsToText("Class")) {
                    return AttributeType.of(AttributeType.Kind.CLASS);
                }
                return null;
            }
            if ("java.lang.String".equals(resolved.getQualifiedName())) {
                return AttributeType.of(AttributeType.Kind.STRING);
            }
            if ("java.lang.Class".equals(resolved.getQualifiedName())) {
                return AttributeType.of(AttributeType.Kind.CLASS);
            }
            if (resolved.isEnum()) {
                List<String> constants = new ArrayList<>();
                for (PsiField field : resolved.getFields()) {
                    if (field instanceof PsiEnumConstant) {
                        constants.add(field.getName());
                    }
                }
                return AttributeType.enumOf(simpleName(resolved), constants);
            }
            if (resolved.isAnnotationType()) {
                TagType nested = nestedTagType.apply(resolved);
                return nested != null ? AttributeType.tagOf(simpleName(resolved), nested) : null;
            }
        }
        return null;
    }
}
