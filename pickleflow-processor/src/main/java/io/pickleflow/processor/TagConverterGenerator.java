package io.pickleflow.processor;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.platform.api.Context;
import io.pickleflow.processor.ProcessorModel.AttrKind;
import io.pickleflow.processor.ProcessorModel.MetaAttrDecl;
import io.pickleflow.processor.ProcessorModel.MetaTagDecl;
import io.pickleflow.processor.api.TagConverter;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Modifier;
import java.lang.annotation.Annotation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Generates zero-reflection JavaPoet {@code TagConverter} record implementations for {@code @Meta} and nested
 * annotation schemas, matching {@code TagValues} semantics and Java {@link Annotation} equality contracts.
 */
final class TagConverterGenerator {

    private static final TypeName ANNOTATION_CLASS_RETURN = ParameterizedTypeName.get(
            ClassName.get(Class.class),
            WildcardTypeName.subtypeOf(Annotation.class));

    private TagConverterGenerator() {}

    static JavaFile generate(
            MetaTagDecl meta,
            Map<String, MetaTagDecl> allMetaTags,
            @Nullable AnnotationSpec generatedAnnotation) {
        TypeSpec.Builder typeBuilder = TypeSpec.classBuilder(meta.converterClass().simpleName())
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addSuperinterface(ParameterizedTypeName.get(
                        ClassName.get(TagConverter.class),
                        meta.annotationClass()));
        if (generatedAnnotation != null) {
            typeBuilder.addAnnotation(generatedAnnotation);
        }
        if (meta.originatingElement() != null) {
            typeBuilder.addOriginatingElement(meta.originatingElement());
        }

        Set<AttrKind> usedScalarKinds = EnumSet.noneOf(AttrKind.class);
        Set<AttrKind> usedArrayKinds = EnumSet.noneOf(AttrKind.class);
        Map<String, TypeName> enumHelpers = new LinkedHashMap<>();
        Map<String, TypeName> enumArrayHelpers = new LinkedHashMap<>();
        Map<String, MetaTagDecl> nestedConverterFields = new LinkedHashMap<>();
        Map<String, String> nestedFieldNames = new LinkedHashMap<>();
        Map<String, String> nestedHelperSuffixes = new LinkedHashMap<>();
        Set<String> usedFieldNames = new HashSet<>();
        Set<String> usedNestedSuffixes = new HashSet<>();
        boolean needsMapToTag = false;

        for (MetaAttrDecl attr : meta.attributes()) {
            switch (attr.kind()) {
                case BOOLEAN, CHAR, INT, LONG, DOUBLE, FLOAT, SHORT, BYTE -> usedScalarKinds.add(attr.kind());
                case STRING -> {}
                case ENUM -> enumHelpers.put(typeIdentifier(attr.componentType()), attr.componentType());
                case ENUM_ARRAY -> {
                    String id = typeIdentifier(attr.componentType());
                    enumHelpers.put(id, attr.componentType());
                    enumArrayHelpers.put(id, attr.componentType());
                }
                case STRING_ARRAY -> usedArrayKinds.add(AttrKind.STRING_ARRAY);
                case BOOLEAN_ARRAY -> {
                    usedScalarKinds.add(AttrKind.BOOLEAN);
                    usedArrayKinds.add(AttrKind.BOOLEAN_ARRAY);
                }
                case CHAR_ARRAY -> {
                    usedScalarKinds.add(AttrKind.CHAR);
                    usedArrayKinds.add(AttrKind.CHAR_ARRAY);
                }
                case INT_ARRAY -> {
                    usedScalarKinds.add(AttrKind.INT);
                    usedArrayKinds.add(AttrKind.INT_ARRAY);
                }
                case LONG_ARRAY -> {
                    usedScalarKinds.add(AttrKind.LONG);
                    usedArrayKinds.add(AttrKind.LONG_ARRAY);
                }
                case DOUBLE_ARRAY -> {
                    usedScalarKinds.add(AttrKind.DOUBLE);
                    usedArrayKinds.add(AttrKind.DOUBLE_ARRAY);
                }
                case FLOAT_ARRAY -> {
                    usedScalarKinds.add(AttrKind.FLOAT);
                    usedArrayKinds.add(AttrKind.FLOAT_ARRAY);
                }
                case SHORT_ARRAY -> {
                    usedScalarKinds.add(AttrKind.SHORT);
                    usedArrayKinds.add(AttrKind.SHORT_ARRAY);
                }
                case BYTE_ARRAY -> {
                    usedScalarKinds.add(AttrKind.BYTE);
                    usedArrayKinds.add(AttrKind.BYTE_ARRAY);
                }
                case NESTED_ANNOTATION, NESTED_ANNOTATION_ARRAY -> {
                    needsMapToTag = true;
                    String nestedQName = Objects.requireNonNull(attr.nestedMetaQualifiedName());
                    MetaTagDecl nestedDecl = Objects.requireNonNull(allMetaTags.get(nestedQName));
                    nestedConverterFields.putIfAbsent(nestedQName, nestedDecl);
                    if (!nestedFieldNames.containsKey(nestedQName)) {
                        String sanitizedSimple = sanitize(nestedDecl.simpleName());
                        nestedFieldNames.put(nestedQName,
                                allocateUnique(usedFieldNames, sanitizedSimple.toUpperCase(Locale.ROOT) + "_CONVERTER"));
                        nestedHelperSuffixes.put(nestedQName,
                                allocateUnique(usedNestedSuffixes, sanitizedSimple));
                    }
                    if (attr.kind() == AttrKind.NESTED_ANNOTATION_ARRAY) {
                        usedArrayKinds.add(AttrKind.NESTED_ANNOTATION_ARRAY);
                    }
                }
            }
        }

        for (var entry : nestedConverterFields.entrySet()) {
            String fieldName = Objects.requireNonNull(nestedFieldNames.get(entry.getKey()));
            ClassName converterClass = entry.getValue().converterClass();
            typeBuilder.addField(FieldSpec.builder(converterClass, fieldName,
                            Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
                    .initializer("new $T()", converterClass)
                    .build());
        }

        typeBuilder.addType(buildBoundRecord(meta))
                .addMethod(buildConvertMethod(meta, nestedFieldNames, nestedHelperSuffixes));

        if (usedScalarKinds.contains(AttrKind.BOOLEAN)) {
            typeBuilder.addMethod(buildToBooleanMethod());
        }
        if (usedScalarKinds.contains(AttrKind.CHAR)) {
            typeBuilder.addMethod(buildToCharMethod());
        }
        if (usedScalarKinds.contains(AttrKind.INT)) {
            typeBuilder.addMethod(buildExactIntMethod("toInt", TypeName.INT, "int", "intValueExact"));
        }
        if (usedScalarKinds.contains(AttrKind.LONG)) {
            typeBuilder.addMethod(buildExactIntMethod("toLong", TypeName.LONG, "long", "longValueExact"));
        }
        if (usedScalarKinds.contains(AttrKind.SHORT)) {
            typeBuilder.addMethod(buildExactIntMethod("toShort", TypeName.SHORT, "short", "shortValueExact"));
        }
        if (usedScalarKinds.contains(AttrKind.BYTE)) {
            typeBuilder.addMethod(buildExactIntMethod("toByte", TypeName.BYTE, "byte", "byteValueExact"));
        }
        if (usedScalarKinds.contains(AttrKind.DOUBLE)) {
            typeBuilder.addMethod(buildFloatingMethod("toDouble", TypeName.DOUBLE, Double.class, "double", "doubleValue"));
        }
        if (usedScalarKinds.contains(AttrKind.FLOAT)) {
            typeBuilder.addMethod(buildFloatingMethod("toFloat", TypeName.FLOAT, Float.class, "float", "floatValue"));
        }
        if (usedScalarKinds.contains(AttrKind.INT)
                || usedScalarKinds.contains(AttrKind.LONG)
                || usedScalarKinds.contains(AttrKind.SHORT)
                || usedScalarKinds.contains(AttrKind.BYTE)
                || usedScalarKinds.contains(AttrKind.DOUBLE)
                || usedScalarKinds.contains(AttrKind.FLOAT)) {
            typeBuilder.addMethod(buildParseDecimalMethod());
        }
        for (var entry : enumHelpers.entrySet()) {
            typeBuilder.addMethod(buildParseEnumMethod(entry.getKey(), entry.getValue()));
        }
        if (usedArrayKinds.contains(AttrKind.STRING_ARRAY)) {
            typeBuilder.addMethod(buildToStringArrayMethod());
        }
        if (usedArrayKinds.contains(AttrKind.BOOLEAN_ARRAY)) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod("toBooleanArray", TypeName.BOOLEAN, "toBoolean"));
        }
        if (usedArrayKinds.contains(AttrKind.CHAR_ARRAY)) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod("toCharArray", TypeName.CHAR, "toChar"));
        }
        if (usedArrayKinds.contains(AttrKind.INT_ARRAY)) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod("toIntArray", TypeName.INT, "toInt"));
        }
        if (usedArrayKinds.contains(AttrKind.LONG_ARRAY)) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod("toLongArray", TypeName.LONG, "toLong"));
        }
        if (usedArrayKinds.contains(AttrKind.DOUBLE_ARRAY)) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod("toDoubleArray", TypeName.DOUBLE, "toDouble"));
        }
        if (usedArrayKinds.contains(AttrKind.FLOAT_ARRAY)) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod("toFloatArray", TypeName.FLOAT, "toFloat"));
        }
        if (usedArrayKinds.contains(AttrKind.SHORT_ARRAY)) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod("toShortArray", TypeName.SHORT, "toShort"));
        }
        if (usedArrayKinds.contains(AttrKind.BYTE_ARRAY)) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod("toByteArray", TypeName.BYTE, "toByte"));
        }
        for (var entry : enumArrayHelpers.entrySet()) {
            typeBuilder.addMethod(buildToEnumArrayMethod(entry.getKey(), entry.getValue()));
        }
        if (needsMapToTag) {
            typeBuilder.addMethod(buildMapToTagMethod());
            Set<String> emittedNested = new HashSet<>();
            for (MetaAttrDecl attr : meta.attributes()) {
                if (attr.kind() == AttrKind.NESTED_ANNOTATION || attr.kind() == AttrKind.NESTED_ANNOTATION_ARRAY) {
                    String nestedQName = Objects.requireNonNull(attr.nestedMetaQualifiedName());
                    if (emittedNested.add(nestedQName)) {
                        MetaTagDecl nestedDecl = Objects.requireNonNull(nestedConverterFields.get(nestedQName));
                        String fieldName = Objects.requireNonNull(nestedFieldNames.get(nestedQName));
                        String suffix = Objects.requireNonNull(nestedHelperSuffixes.get(nestedQName));
                        typeBuilder.addMethod(buildNestedHelperMethod(nestedDecl, fieldName, suffix));
                        if (attr.kind() == AttrKind.NESTED_ANNOTATION_ARRAY) {
                            typeBuilder.addMethod(buildNestedArrayHelperMethod(nestedDecl, suffix));
                        }
                    }
                }
            }
        }

        return JavaFile.builder(meta.converterClass().packageName(), typeBuilder.build())
                .indent("    ")
                .skipJavaLangImports(true)
                .build();
    }

    private static TypeSpec buildBoundRecord(MetaTagDecl meta) {
        List<MetaAttrDecl> attrs = meta.attributes();
        List<ParameterSpec> components = new ArrayList<>(attrs.size());
        for (MetaAttrDecl attr : attrs) {
            components.add(ParameterSpec.builder(attr.type(), attr.name()).build());
        }
        MethodSpec ctor = MethodSpec.constructorBuilder()
                .addParameters(components)
                .build();

        MethodSpec annotationType = MethodSpec.methodBuilder("annotationType")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(ANNOTATION_CLASS_RETURN)
                .addStatement("return $T.class", meta.annotationClass())
                .build();

        return TypeSpec.recordBuilder("Bound")
                .addModifiers(Modifier.PRIVATE)
                .addSuperinterface(meta.annotationClass())
                .recordConstructor(ctor)
                .addMethod(annotationType)
                .addMethod(buildEqualsMethod(meta))
                .addMethod(buildHashCodeMethod(meta))
                .build();
    }

    private static MethodSpec buildEqualsMethod(MetaTagDecl meta) {
        MethodSpec.Builder method = MethodSpec.methodBuilder("equals")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(boolean.class)
                .addParameter(Object.class, "o")
                .beginControlFlow("if (this == o)")
                .addStatement("return true")
                .endControlFlow()
                .beginControlFlow("if (!(o instanceof $T other))", meta.annotationClass())
                .addStatement("return false")
                .endControlFlow();
        for (MetaAttrDecl attr : meta.attributes()) {
            String n = attr.name();
            CodeBlock cmp = switch (attr.kind()) {
                case STRING_ARRAY, BOOLEAN_ARRAY, CHAR_ARRAY, INT_ARRAY, LONG_ARRAY,
                        DOUBLE_ARRAY, FLOAT_ARRAY, SHORT_ARRAY, BYTE_ARRAY, ENUM_ARRAY, NESTED_ANNOTATION_ARRAY ->
                        CodeBlock.of("!$T.equals(this.$N, other.$N())", Arrays.class, n, n);
                case DOUBLE -> CodeBlock.of("$T.compare(this.$N, other.$N()) != 0", Double.class, n, n);
                case FLOAT -> CodeBlock.of("$T.compare(this.$N, other.$N()) != 0", Float.class, n, n);
                case BOOLEAN, CHAR, INT, LONG, SHORT, BYTE -> CodeBlock.of("this.$N != other.$N()", n, n);
                case STRING, ENUM, NESTED_ANNOTATION ->
                        CodeBlock.of("!$T.equals(this.$N, other.$N())", Objects.class, n, n);
            };
            method.beginControlFlow("if ($L)", cmp)
                    .addStatement("return false")
                    .endControlFlow();
        }
        method.addStatement("return true");
        return method.build();
    }

    private static MethodSpec buildHashCodeMethod(MetaTagDecl meta) {
        MethodSpec.Builder method = MethodSpec.methodBuilder("hashCode")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(int.class)
                .addStatement("int hash = 0");
        for (MetaAttrDecl attr : meta.attributes()) {
            String n = attr.name();
            CodeBlock valHash = switch (attr.kind()) {
                case STRING_ARRAY, BOOLEAN_ARRAY, CHAR_ARRAY, INT_ARRAY, LONG_ARRAY,
                        DOUBLE_ARRAY, FLOAT_ARRAY, SHORT_ARRAY, BYTE_ARRAY, ENUM_ARRAY, NESTED_ANNOTATION_ARRAY ->
                        CodeBlock.of("$T.hashCode(this.$N)", Arrays.class, n);
                case BOOLEAN -> CodeBlock.of("$T.hashCode(this.$N)", Boolean.class, n);
                case CHAR -> CodeBlock.of("$T.hashCode(this.$N)", Character.class, n);
                case INT -> CodeBlock.of("$T.hashCode(this.$N)", Integer.class, n);
                case LONG -> CodeBlock.of("$T.hashCode(this.$N)", Long.class, n);
                case DOUBLE -> CodeBlock.of("$T.hashCode(this.$N)", Double.class, n);
                case FLOAT -> CodeBlock.of("$T.hashCode(this.$N)", Float.class, n);
                case SHORT -> CodeBlock.of("$T.hashCode(this.$N)", Short.class, n);
                case BYTE -> CodeBlock.of("$T.hashCode(this.$N)", Byte.class, n);
                case STRING, ENUM, NESTED_ANNOTATION -> CodeBlock.of("$T.hashCode(this.$N)", Objects.class, n);
            };
            method.addStatement("hash += (127 * $S.hashCode()) ^ $L", n, valHash);
        }
        method.addStatement("return hash");
        return method.build();
    }

    private static MethodSpec buildConvertMethod(
            MetaTagDecl meta,
            Map<String, String> nestedFieldNames,
            Map<String, String> nestedHelperSuffixes) {
        MethodSpec.Builder method = MethodSpec.methodBuilder("convert")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(meta.annotationClass())
                .addParameter(Tag.class, "tag")
                .addParameter(Context.class, "context")
                .addStatement("$T.requireNonNull(tag, $S)", Objects.class, "tag")
                .addStatement("$T.requireNonNull(context, $S)", Objects.class, "context");

        List<MetaAttrDecl> attrs = meta.attributes();
        List<CodeBlock> argRefs = new ArrayList<>(attrs.size());
        Set<String> usedLocals = new HashSet<>();
        usedLocals.add("tag");
        usedLocals.add("context");

        for (MetaAttrDecl attr : attrs) {
            String valVar = allocateUnique(usedLocals, attr.name(), "bound" + capitalize(attr.name()));
            argRefs.add(CodeBlock.of("$N", valVar));

            boolean singleNonValueFallback = attrs.size() == 1 && !"value".equals(attr.name());
            CodeBlock optionalRaw = singleNonValueFallback
                    ? CodeBlock.of("tag.attribute($S).or(() -> tag.attribute($S))", attr.name(), "value")
                    : CodeBlock.of("tag.attribute($S)", attr.name());
            CodeBlock mapped = CodeBlock.of("$L.map(raw -> $L)",
                    optionalRaw,
                    presentConversionExpr(attr, CodeBlock.of("raw"), nestedHelperSuffixes));

            CodeBlock defaultValue = attr.defaultValue();
            if (defaultValue == null) {
                method.addStatement("$T $N = $L.orElseThrow(() -> new $T($S))",
                        attr.type(),
                        valVar,
                        mapped,
                        IllegalStateException.class,
                        "Missing required attribute '" + attr.name() + "' on @" + meta.tagName());
            } else {
                CodeBlock defaultExpr;
                if (attr.kind() == AttrKind.NESTED_ANNOTATION) {
                    String nestedQName = Objects.requireNonNull(attr.nestedMetaQualifiedName());
                    String fieldName = Objects.requireNonNull(nestedFieldNames.get(nestedQName));
                    defaultExpr = CodeBlock.of("$N.convert($L, context)", fieldName, defaultValue);
                } else if (attr.kind() == AttrKind.NESTED_ANNOTATION_ARRAY) {
                    String nestedQName = Objects.requireNonNull(attr.nestedMetaQualifiedName());
                    String suffix = Objects.requireNonNull(nestedHelperSuffixes.get(nestedQName));
                    defaultExpr = CodeBlock.of("to$LArray($L, context)", suffix, defaultValue);
                } else {
                    defaultExpr = defaultValue;
                }
                if (attr.kind() == AttrKind.NESTED_ANNOTATION || attr.kind() == AttrKind.NESTED_ANNOTATION_ARRAY) {
                    method.addStatement("$T $N = $L.orElseGet(() -> $L)",
                            attr.type(), valVar, mapped, defaultExpr);
                } else {
                    method.addStatement("$T $N = $L.orElse($L)",
                            attr.type(), valVar, mapped, defaultExpr);
                }
            }
        }

        method.addStatement("return new Bound($L)", CodeBlock.join(argRefs, ", "));
        return method.build();
    }

    private static CodeBlock presentConversionExpr(
            MetaAttrDecl attr,
            CodeBlock rawExpr,
            Map<String, String> nestedHelperSuffixes) {
        return switch (attr.kind()) {
            case STRING -> CodeBlock.of("$T.valueOf($L)", String.class, rawExpr);
            case BOOLEAN -> CodeBlock.of("toBoolean($L)", rawExpr);
            case CHAR -> CodeBlock.of("toChar($L)", rawExpr);
            case INT -> CodeBlock.of("toInt($L)", rawExpr);
            case LONG -> CodeBlock.of("toLong($L)", rawExpr);
            case DOUBLE -> CodeBlock.of("toDouble($L)", rawExpr);
            case FLOAT -> CodeBlock.of("toFloat($L)", rawExpr);
            case SHORT -> CodeBlock.of("toShort($L)", rawExpr);
            case BYTE -> CodeBlock.of("toByte($L)", rawExpr);
            case ENUM -> CodeBlock.of("parse$L($L)", typeIdentifier(attr.componentType()), rawExpr);
            case NESTED_ANNOTATION -> {
                String nestedQName = Objects.requireNonNull(attr.nestedMetaQualifiedName());
                String suffix = Objects.requireNonNull(nestedHelperSuffixes.get(nestedQName));
                yield CodeBlock.of("to$L($L, context)", suffix, rawExpr);
            }
            case STRING_ARRAY -> CodeBlock.of("toStringArray($L)", rawExpr);
            case BOOLEAN_ARRAY -> CodeBlock.of("toBooleanArray($L)", rawExpr);
            case CHAR_ARRAY -> CodeBlock.of("toCharArray($L)", rawExpr);
            case INT_ARRAY -> CodeBlock.of("toIntArray($L)", rawExpr);
            case LONG_ARRAY -> CodeBlock.of("toLongArray($L)", rawExpr);
            case DOUBLE_ARRAY -> CodeBlock.of("toDoubleArray($L)", rawExpr);
            case FLOAT_ARRAY -> CodeBlock.of("toFloatArray($L)", rawExpr);
            case SHORT_ARRAY -> CodeBlock.of("toShortArray($L)", rawExpr);
            case BYTE_ARRAY -> CodeBlock.of("toByteArray($L)", rawExpr);
            case ENUM_ARRAY -> CodeBlock.of("to$LArray($L)", typeIdentifier(attr.componentType()), rawExpr);
            case NESTED_ANNOTATION_ARRAY -> {
                String nestedQName = Objects.requireNonNull(attr.nestedMetaQualifiedName());
                String suffix = Objects.requireNonNull(nestedHelperSuffixes.get(nestedQName));
                yield CodeBlock.of("to$LArray($L, context)", suffix, rawExpr);
            }
        };
    }

    private static MethodSpec buildToBooleanMethod() {
        return MethodSpec.methodBuilder("toBoolean")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(boolean.class)
                .addParameter(Object.class, "raw")
                .beginControlFlow("if (raw instanceof $T b)", Boolean.class)
                .addStatement("return b")
                .endControlFlow()
                .addStatement("$T text = $T.valueOf(raw).trim()", String.class, String.class)
                .beginControlFlow("if ($S.equalsIgnoreCase(text))", "true")
                .addStatement("return true")
                .endControlFlow()
                .beginControlFlow("if ($S.equalsIgnoreCase(text))", "false")
                .addStatement("return false")
                .endControlFlow()
                .addStatement("throw new $T($S + text + $S)", IllegalArgumentException.class, "Invalid boolean '", "'")
                .build();
    }

    private static MethodSpec buildToCharMethod() {
        return MethodSpec.methodBuilder("toChar")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(char.class)
                .addParameter(Object.class, "raw")
                .beginControlFlow("if (raw instanceof $T c)", Character.class)
                .addStatement("return c")
                .endControlFlow()
                .addStatement("$T text = $T.valueOf(raw)", String.class, String.class)
                .beginControlFlow("if (text.length() == 1)")
                .addStatement("return text.charAt(0)")
                .endControlFlow()
                .addStatement("$T trimmed = text.trim()", String.class)
                .beginControlFlow("if (trimmed.length() == 1)")
                .addStatement("return trimmed.charAt(0)")
                .endControlFlow()
                .addStatement("throw new $T($S + text + $S)", IllegalArgumentException.class, "Expected single character, got '", "'")
                .build();
    }

    private static MethodSpec buildParseDecimalMethod() {
        return MethodSpec.methodBuilder("parseDecimal")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(BigDecimal.class)
                .addParameter(Object.class, "raw")
                .beginControlFlow("if (raw instanceof $T bd)", BigDecimal.class)
                .addStatement("return bd")
                .endControlFlow()
                .addStatement("$T text = raw instanceof $T n ? n.toString() : $T.valueOf(raw).trim()",
                        String.class, Number.class, String.class)
                .beginControlFlow("try")
                .addStatement("return new $T(text)", BigDecimal.class)
                .nextControlFlow("catch ($T e)", NumberFormatException.class)
                .addStatement("throw new $T($S + text + $S, e)", IllegalArgumentException.class, "'", "' is not a number")
                .endControlFlow()
                .build();
    }

    private static MethodSpec buildExactIntMethod(
            String methodName,
            TypeName returnType,
            String kindLabel,
            String exactMethod) {
        return MethodSpec.methodBuilder(methodName)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(returnType)
                .addParameter(Object.class, "raw")
                .beginControlFlow("try")
                .addStatement("return parseDecimal(raw).$L()", exactMethod)
                .nextControlFlow("catch ($T e)", ArithmeticException.class)
                .addStatement("throw new $T($S + raw + $S + $S, e)",
                        IllegalArgumentException.class, "'", "' is not a valid ", kindLabel)
                .endControlFlow()
                .build();
    }

    private static MethodSpec buildFloatingMethod(
            String methodName,
            TypeName returnType,
            Class<?> boxedType,
            String kindLabel,
            String valueMethod) {
        return MethodSpec.methodBuilder(methodName)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(returnType)
                .addParameter(Object.class, "raw")
                .addStatement("$T val = parseDecimal(raw).$L()", returnType, valueMethod)
                .beginControlFlow("if (!$T.isFinite(val))", boxedType)
                .addStatement("throw new $T($S + raw + $S + $S)",
                        IllegalArgumentException.class, "'", "' is out of range for ", kindLabel)
                .endControlFlow()
                .addStatement("return val")
                .build();
    }

    private static MethodSpec buildParseEnumMethod(String enumId, TypeName enumType) {
        return MethodSpec.methodBuilder("parse" + enumId)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(enumType)
                .addParameter(Object.class, "raw")
                .addStatement("$T text = $T.valueOf(raw).trim()", String.class, String.class)
                .addStatement("int dot = text.lastIndexOf('.')")
                .addStatement("$T name = dot >= 0 ? text.substring(dot + 1) : text", String.class)
                .beginControlFlow("for ($T constant : $T.values())", enumType, enumType)
                .beginControlFlow("if (constant.name().equalsIgnoreCase(name))")
                .addStatement("return constant")
                .endControlFlow()
                .endControlFlow()
                .addStatement("throw new $T($S + name + $S)",
                        IllegalArgumentException.class, "No enum constant '", "' for " + enumType)
                .build();
    }

    private static MethodSpec buildToEnumArrayMethod(String enumId, TypeName enumType) {
        TypeName arrayType = ArrayTypeName.of(enumType);
        return MethodSpec.methodBuilder("to" + enumId + "Array")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(arrayType)
                .addParameter(Object.class, "raw")
                .beginControlFlow("if (raw instanceof $T<?> list)", List.class)
                .addStatement("$T[] out = new $T[list.size()]", enumType, enumType)
                .beginControlFlow("for (int i = 0; i < list.size(); i++)")
                .addStatement("out[i] = parse$L(list.get(i))", enumId)
                .endControlFlow()
                .addStatement("return out")
                .endControlFlow()
                .addStatement("return new $T[] {parse$L(raw)}", enumType, enumId)
                .build();
    }

    private static MethodSpec buildToStringArrayMethod() {
        return MethodSpec.methodBuilder("toStringArray")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(String[].class)
                .addParameter(Object.class, "raw")
                .beginControlFlow("if (raw instanceof $T<?> list)", List.class)
                .addStatement("$T[] out = new $T[list.size()]", String.class, String.class)
                .beginControlFlow("for (int i = 0; i < list.size(); i++)")
                .addStatement("out[i] = $T.valueOf(list.get(i))", String.class)
                .endControlFlow()
                .addStatement("return out")
                .endControlFlow()
                .addStatement("return new $T[] {$T.valueOf(raw)}", String.class, String.class)
                .build();
    }

    private static MethodSpec buildPrimitiveArrayMethod(
            String methodName,
            TypeName elementType,
            String elementConverter) {
        TypeName arrayType = ArrayTypeName.of(elementType);
        return MethodSpec.methodBuilder(methodName)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(arrayType)
                .addParameter(Object.class, "raw")
                .beginControlFlow("if (raw instanceof $T<?> list)", List.class)
                .addStatement("$T[] out = new $T[list.size()]", elementType, elementType)
                .beginControlFlow("for (int i = 0; i < list.size(); i++)")
                .addStatement("out[i] = $L(list.get(i))", elementConverter)
                .endControlFlow()
                .addStatement("return out")
                .endControlFlow()
                .addStatement("return new $T[] {$L(raw)}", elementType, elementConverter)
                .build();
    }

    private static MethodSpec buildMapToTagMethod() {
        return MethodSpec.methodBuilder("mapToTag")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(Tag.class)
                .addParameter(String.class, "name")
                .addParameter(ParameterizedTypeName.get(
                        ClassName.get(Map.class),
                        WildcardTypeName.subtypeOf(Object.class),
                        WildcardTypeName.subtypeOf(Object.class)), "rawMap")
                .addStatement("$T<$T, $T> attrs = new $T<>(rawMap.size())",
                        Map.class, String.class, Object.class, LinkedHashMap.class)
                .beginControlFlow("for ($T.Entry<?, ?> entry : rawMap.entrySet())", Map.class)
                .beginControlFlow("if (!(entry.getKey() instanceof $T key))", String.class)
                .addStatement("throw new $T($S + name)", IllegalArgumentException.class, "Expected String attribute name in @")
                .endControlFlow()
                .beginControlFlow("if (entry.getValue() != null)")
                .addStatement("attrs.put(key, entry.getValue())")
                .endControlFlow()
                .endControlFlow()
                .addStatement("return $T.of(name, attrs)", Tag.class)
                .build();
    }

    private static MethodSpec buildNestedHelperMethod(MetaTagDecl nestedDecl, String converterField, String suffix) {
        return MethodSpec.methodBuilder("to" + suffix)
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(nestedDecl.annotationClass())
                .addParameter(Object.class, "raw")
                .addParameter(Context.class, "context")
                .beginControlFlow("if (raw instanceof $T tag)", Tag.class)
                .addStatement("return $N.convert(tag, context)", converterField)
                .endControlFlow()
                .beginControlFlow("if (raw instanceof $T<?, ?> map)", Map.class)
                .addStatement("return $N.convert(mapToTag($S, map), context)", converterField, nestedDecl.tagName())
                .endControlFlow()
                .addStatement("throw new $T($S + $T.valueOf(raw))",
                        IllegalArgumentException.class,
                        "Expected { ... } object for @" + nestedDecl.tagName() + ", got ",
                        String.class)
                .build();
    }

    private static MethodSpec buildNestedArrayHelperMethod(MetaTagDecl nestedDecl, String suffix) {
        TypeName arrayType = ArrayTypeName.of(nestedDecl.annotationClass());
        return MethodSpec.methodBuilder("to" + suffix + "Array")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(arrayType)
                .addParameter(Object.class, "raw")
                .addParameter(Context.class, "context")
                .beginControlFlow("if (raw instanceof $T<?> list)", List.class)
                .addStatement("$T[] out = new $T[list.size()]",
                        nestedDecl.annotationClass(), nestedDecl.annotationClass())
                .beginControlFlow("for (int i = 0; i < list.size(); i++)")
                .addStatement("out[i] = to$L(list.get(i), context)", suffix)
                .endControlFlow()
                .addStatement("return out")
                .endControlFlow()
                .addStatement("return new $T[] {to$L(raw, context)}", nestedDecl.annotationClass(), suffix)
                .build();
    }

    private static String typeIdentifier(TypeName type) {
        return sanitize(type.toString());
    }

    private static String sanitize(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sb.append(Character.isJavaIdentifierPart(c) ? c : '_');
        }
        return sb.toString();
    }

    private static String allocateUnique(Set<String> used, String preferred) {
        return allocateUnique(used, preferred, preferred + "Val");
    }

    private static String allocateUnique(Set<String> used, String preferred, String fallback) {
        String candidate = used.contains(preferred) ? fallback : preferred;
        int suffix = 2;
        while (!used.add(candidate)) {
            candidate = fallback + suffix++;
        }
        return candidate;
    }

    private static String capitalize(String name) {
        if (name.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }
}
