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
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTagException;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.platform.api.Context;
import io.pickleflow.processor.ProcessorModel.MetaAttrDecl;
import io.pickleflow.processor.ProcessorModel.MetaTagDecl;
import io.pickleflow.processor.api.TagConverter;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Modifier;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Generates zero-reflection {@code TagConverter}s for {@code @Meta} and nested annotation types. Each embeds its
 * {@link TagType} as {@code TYPE}, reads tags with {@link TagValues} (the rules editors and validation use), and binds
 * the plain values to an annotation instance honouring {@code @AliasFor} and defaults from {@code TYPE}.
 */
final class TagConverterGenerator {

    private static final TypeName ANNOTATION_CLASS_RETURN = ParameterizedTypeName.get(
            ClassName.get(Class.class),
            WildcardTypeName.subtypeOf(Annotation.class));
    private static final TypeName PLAIN_VALUES = ParameterizedTypeName.get(Map.class, String.class, Object.class);

    private TagConverterGenerator() {}

    static JavaFile generate(
            MetaTagDecl meta,
            Map<String, MetaTagDecl> allMetaTags,
            @Nullable AnnotationSpec generatedAnnotation) {
        Map<String, ClassName> convertersById = new HashMap<>();
        for (MetaTagDecl decl : allMetaTags.values()) {
            convertersById.put(decl.tagType().id(), decl.converterClass());
        }
        TypeSpec.Builder typeBuilder = TypeSpec.classBuilder(meta.converterClass().simpleName())
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addSuperinterface(ParameterizedTypeName.get(ClassName.get(TagConverter.class), meta.annotationClass()))
                .addField(FieldSpec.builder(TagType.class, "TYPE", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
                        .addJavadoc("The tag type of {@link $T}, read from its declaration at compile time.\n",
                                meta.annotationClass())
                        .initializer(tagTypeLiteral(meta.tagType(), convertersById, false))
                        .build())
                .addMethod(buildConvertMethod(meta))
                .addMethod(buildOfMethod(meta, allMetaTags))
                .addMethod(buildValueMethod())
                .addType(buildBoundRecord(meta));
        Set<TypeName> arrays = new LinkedHashSet<>();
        for (MetaAttrDecl attr : meta.attributes()) {
            if (attr.componentType().isPrimitive() && attr.type() instanceof ArrayTypeName) {
                arrays.add(attr.componentType());
            }
        }
        for (TypeName component : arrays) {
            typeBuilder.addMethod(buildPrimitiveArrayMethod(component));
        }
        if (generatedAnnotation != null) {
            typeBuilder.addAnnotation(generatedAnnotation);
        }
        if (meta.originatingElement() != null) {
            typeBuilder.addOriginatingElement(meta.originatingElement());
        }
        return JavaFile.builder(meta.converterClass().packageName(), typeBuilder.build())
                .indent("    ")
                .skipJavaLangImports(true)
                .build();
    }

    private static MethodSpec buildConvertMethod(MetaTagDecl meta) {
        return MethodSpec.methodBuilder("convert")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(meta.annotationClass())
                .addParameter(Tag.class, "tag")
                .addParameter(Context.class, "context")
                .addStatement("$T.requireNonNull(tag, $S)", Objects.class, "tag")
                .addStatement("$T.requireNonNull(context, $S)", Objects.class, "context")
                .addStatement("return of($T.values(TYPE, tag))", TagValues.class)
                .build();
    }

    /** {@code of(Map)}: binds the plain values {@link TagValues} reads (nested tags included) to the annotation. */
    private static MethodSpec buildOfMethod(MetaTagDecl meta, Map<String, MetaTagDecl> allMetaTags) {
        MethodSpec.Builder method = MethodSpec.methodBuilder("of")
                .addJavadoc("Binds {@link $T} from plain tag values (see {@link $T}); omitted ones take defaults.\n",
                        meta.annotationClass(), TagValues.class)
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(meta.annotationClass())
                .addParameter(PLAIN_VALUES, "values")
                .addStatement("$T.requireNonNull(values, $S)", Objects.class, "values");
        List<CodeBlock> args = new ArrayList<>(meta.attributes().size());
        for (MetaAttrDecl attr : meta.attributes()) {
            args.add(bindExpr(attr, CodeBlock.of("value(values, $S)", attr.name()), allMetaTags));
        }
        return method.addStatement("return new Bound($L)", CodeBlock.join(args, ",\n")).build();
    }

    /** {@code value(values, name)}: the value given for an attribute or one of its aliases, else its default. */
    private static MethodSpec buildValueMethod() {
        return MethodSpec.methodBuilder("value")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(Object.class)
                .addParameter(PLAIN_VALUES, "values")
                .addParameter(String.class, "name")
                .beginControlFlow("for ($T attribute : TYPE.attributes())", TagAttribute.class)
                .beginControlFlow("if (attribute.name().equals(name))")
                .addStatement("$T value = values.get(name)", Object.class)
                .beginControlFlow("for (int i = 0; value == null && i < attribute.aliases().size(); i++)")
                .addStatement("value = values.get(attribute.aliases().get(i))")
                .endControlFlow()
                .beginControlFlow("if (value == null)")
                .addStatement("value = attribute.defaultValue()")
                .endControlFlow()
                .beginControlFlow("if (value == null)")
                .addStatement("throw new $T($S + TYPE.name() + $S + name + $S)", MetaTagException.class,
                        "Meta tag @", " is missing required attribute '", "'")
                .endControlFlow()
                .addStatement("return value")
                .endControlFlow()
                .endControlFlow()
                .addStatement("throw new $T($S + TYPE.name() + $S + name)", IllegalStateException.class,
                        "@", " declares no attribute ")
                .build();
    }

    /** Casts one plain value ({@code raw}) to the attribute's Java type. */
    private static CodeBlock bindExpr(MetaAttrDecl attr, CodeBlock raw, Map<String, MetaTagDecl> allMetaTags) {
        TypeName component = attr.componentType();
        return switch (attr.kind()) {
            case STRING -> CodeBlock.of("($T) $L", String.class, raw);
            case BOOLEAN -> CodeBlock.of("($T) $L", Boolean.class, raw);
            case CHAR -> CodeBlock.of("($T) $L", Character.class, raw);
            case BYTE -> CodeBlock.of("($T) $L", Byte.class, raw);
            case SHORT -> CodeBlock.of("($T) $L", Short.class, raw);
            case INT -> CodeBlock.of("($T) $L", Integer.class, raw);
            case LONG -> CodeBlock.of("($T) $L", Long.class, raw);
            case FLOAT -> CodeBlock.of("($T) $L", Float.class, raw);
            case DOUBLE -> CodeBlock.of("($T) $L", Double.class, raw);
            case ENUM -> CodeBlock.of("$T.valueOf(($T) $L)", component, String.class, raw);
            case NESTED_ANNOTATION -> CodeBlock.of("$T.of(($T) $L)", nestedConverter(attr, allMetaTags),
                    PLAIN_VALUES, raw);
            case STRING_ARRAY -> CodeBlock.of("(($T<?>) $L).toArray($T[]::new)", List.class, raw, String.class);
            case ENUM_ARRAY -> CodeBlock.of("(($T<?>) $L).stream().map(item -> $T.valueOf(($T) item)).toArray($T[]::new)",
                    List.class, raw, component, String.class, component);
            case NESTED_ANNOTATION_ARRAY -> CodeBlock.of(
                    "(($T<?>) $L).stream().map(item -> $T.of(($T) item)).toArray($T[]::new)",
                    List.class, raw, nestedConverter(attr, allMetaTags), PLAIN_VALUES, component);
            case BOOLEAN_ARRAY, CHAR_ARRAY, BYTE_ARRAY, SHORT_ARRAY, INT_ARRAY, LONG_ARRAY, FLOAT_ARRAY, DOUBLE_ARRAY ->
                    CodeBlock.of("$N($L)", primitiveArrayMethodName(component), raw);
        };
    }

    /** {@code ints(raw)} and the like: a primitive array from a list of boxed plain values. */
    private static MethodSpec buildPrimitiveArrayMethod(TypeName component) {
        TypeName array = ArrayTypeName.of(component);
        return MethodSpec.methodBuilder(primitiveArrayMethodName(component))
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(array)
                .addParameter(Object.class, "raw")
                .addStatement("$T<?> items = ($T<?>) raw", List.class, List.class)
                .addStatement("$T out = new $T[items.size()]", array, component)
                .beginControlFlow("for (int i = 0; i < out.length; i++)")
                .addStatement("out[i] = ($T) items.get(i)", component.box())
                .endControlFlow()
                .addStatement("return out")
                .build();
    }

    private static String primitiveArrayMethodName(TypeName component) {
        return component + "s";
    }

    private static ClassName nestedConverter(MetaAttrDecl attr, Map<String, MetaTagDecl> allMetaTags) {
        String nested = Objects.requireNonNull(attr.nestedMetaQualifiedName(), "a nested attribute names its type");
        return Objects.requireNonNull(allMetaTags.get(nested), nested).converterClass();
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

    /** A Java expression rebuilding {@code type}; nested tag types refer to their own converter's {@code TYPE}. */
    private static CodeBlock tagTypeLiteral(TagType type, Map<String, ClassName> convertersById, boolean nested) {
        ClassName converter = convertersById.get(type.id());
        if (nested && converter != null) {
            return CodeBlock.of("$T.TYPE", converter);
        }
        List<CodeBlock> targets = new ArrayList<>(type.targets().size());
        for (MetaTarget target : type.targets()) {
            targets.add(CodeBlock.of("$T.$L", MetaTarget.class, target.name()));
        }
        List<CodeBlock> attributes = new ArrayList<>(type.attributes().size());
        for (TagAttribute attribute : type.attributes()) {
            attributes.add(CodeBlock.of("new $T($S, $L, $L, $L)", TagAttribute.class, attribute.name(),
                    attributeTypeLiteral(attribute.type(), convertersById),
                    attribute.defaultValue() == null ? CodeBlock.of("null") : plainLiteral(attribute.defaultValue()),
                    stringList(attribute.aliases())));
        }
        return CodeBlock.of("new $T($S, $S, $L, $S, $L, $L, $S,\n$L)", TagType.class, type.id(), type.name(),
                stringList(type.aliases()), type.description(), list(targets), type.repeatable(),
                type.deprecatedReason(), attributes.isEmpty()
                        ? CodeBlock.of("$T.of()", List.class)
                        : CodeBlock.of("$T.of(\n$L)", List.class, CodeBlock.join(attributes, ",\n")));
    }

    private static CodeBlock attributeTypeLiteral(AttributeType type, Map<String, ClassName> convertersById) {
        TagType nested = type.nested();
        return CodeBlock.of("new $T($T.$L, $L, $S, $L, $L)", AttributeType.class, AttributeType.Kind.class,
                type.kind().name(), type.array(), type.name(), stringList(type.constants()),
                nested == null ? CodeBlock.of("null") : tagTypeLiteral(nested, convertersById, true));
    }

    /** A Java expression for a plain value: text, a boxed primitive, a list, or a map. */
    private static CodeBlock plainLiteral(Object value) {
        return switch (value) {
            case String text -> CodeBlock.of("$S", text);
            case Boolean bool -> CodeBlock.of("$L", bool);
            case Character ch -> CodeBlock.of("$T.valueOf((char) $L)", Character.class, (int) ch);
            case Byte n -> CodeBlock.of("$T.valueOf((byte) $L)", Byte.class, n);
            case Short n -> CodeBlock.of("$T.valueOf((short) $L)", Short.class, n);
            case Integer n -> CodeBlock.of("$L", n);
            case Long n -> CodeBlock.of("$LL", n);
            case Float n -> CodeBlock.of("$T.intBitsToFloat($L)", Float.class, Float.floatToIntBits(n));
            case Double n -> CodeBlock.of("$T.longBitsToDouble($LL)", Double.class, Double.doubleToLongBits(n));
            case List<?> items -> {
                List<CodeBlock> literals = new ArrayList<>(items.size());
                for (Object item : items) {
                    literals.add(plainLiteral(item));
                }
                yield list(literals);
            }
            case Map<?, ?> map -> {
                List<CodeBlock> entries = new ArrayList<>(map.size());
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    entries.add(CodeBlock.of("$T.entry($S, $L)", Map.class, entry.getKey(),
                            plainLiteral(entry.getValue())));
                }
                yield entries.isEmpty() ? CodeBlock.of("$T.of()", Map.class)
                        : CodeBlock.of("$T.ofEntries($L)", Map.class, CodeBlock.join(entries, ", "));
            }
            default -> throw new IllegalStateException("not a plain tag value: " + value.getClass().getName());
        };
    }

    private static CodeBlock stringList(List<String> values) {
        List<CodeBlock> literals = new ArrayList<>(values.size());
        for (String value : values) {
            literals.add(CodeBlock.of("$S", value));
        }
        return list(literals);
    }

    private static CodeBlock list(List<CodeBlock> items) {
        return CodeBlock.of("$T.of($L)", List.class, CodeBlock.join(items, ", "));
    }
}
