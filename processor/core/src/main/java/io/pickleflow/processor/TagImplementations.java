package io.pickleflow.processor;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Types;
import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * The classes implementing tag annotations, so that a tag becomes an instance of its annotation without reflection:
 * {@code Retry__Tag implements Retry}, in the annotation's package, with the members, equality, hash code and text
 * {@link Annotation} specifies, and {@code Retry__Tag.of(values)} making one from a tag's plain values (as
 * {@code TagValues.values} reads them), its omitted attributes at their defaults.
 */
final class TagImplementations {

    private final Types types;
    private final Function<TypeElement, @Nullable TagType> tagTypes;
    private final Set<TypeElement> needed = new LinkedHashSet<>();
    /** Whether the implementation being written makes a {@code Class} from its name. */
    private boolean namesClasses;

    /**
     * @param types    the compilation's types
     * @param tagTypes the tag type of an annotation type, for its attributes' defaults
     */
    TagImplementations(Types types, Function<TypeElement, @Nullable TagType> tagTypes) {
        this.types = types;
        this.tagTypes = tagTypes;
    }

    /**
     * @return the annotation types whose implementations the code generated so far constructs
     */
    Set<TypeElement> needed() {
        return needed;
    }

    /**
     * @param annotation an annotation type
     * @return its implementation's name, such as {@code com.acme.Tags_Retry__Tag} for {@code com.acme.Tags.Retry}
     */
    static ClassName implementationName(TypeElement annotation) {
        List<String> names = new ArrayList<>();
        Element element = annotation;
        while (element instanceof TypeElement type) {
            names.add(0, type.getSimpleName().toString());
            element = element.getEnclosingElement();
        }
        String packageName = element instanceof PackageElement pkg ? pkg.getQualifiedName().toString() : "";
        return ClassName.get(packageName, String.join("_", names) + "__Tag");
    }

    /**
     * An expression making {@code annotation}'s instance from {@code values}, the plain values of a tag, needing its
     * implementation and those of the annotations nested in it.
     *
     * @param annotation the annotation type
     * @param values     an expression of the values, a {@code Map<String, Object>}
     * @return the expression
     */
    CodeBlock instance(TypeElement annotation, CodeBlock values) {
        need(annotation);
        return CodeBlock.of("$T.of($L)", implementationName(annotation), values);
    }

    private void need(TypeElement annotation) {
        if (!needed.add(annotation)) {
            return;
        }
        for (ExecutableElement member : members(annotation)) {
            TypeMirror type = member.getReturnType();
            TypeMirror element = type instanceof ArrayType array ? array.getComponentType() : type;
            if (isAnnotation(element)) {
                need((TypeElement) ((DeclaredType) element).asElement());
            }
        }
    }

    /** {@code of(values)}: each member from its plain value, else its default, else as a missing value says. */
    private MethodSpec of(TypeElement annotation, ClassName name) {
        TagType tagType = tagTypes.apply(annotation);
        MethodSpec.Builder method = MethodSpec.methodBuilder("of")
                .addJavadoc("@param values a tag's plain values, by attribute name\n@return the annotation they make\n")
                .addAnnotation(AnnotationSpec.builder(SuppressWarnings.class)
                        .addMember("value", "{$S, $S}", "unchecked", "rawtypes").build())
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(ClassName.get(annotation))
                .addParameter(ParameterizedTypeName.get(ClassName.get(Map.class), ClassName.get(String.class),
                        ClassName.get(Object.class)), "values");
        List<CodeBlock> arguments = new ArrayList<>();
        int n = 0;
        for (ExecutableElement member : members(annotation)) {
            String attribute = member.getSimpleName().toString();
            TagAttribute declared = tagType == null ? null : tagType.attribute(attribute).orElse(null);
            Object fallback = declared == null ? null : declared.defaultValue();
            String value = "v" + n;
            if (fallback != null) {
                method.addStatement("$T $N = values.containsKey($S) ? values.get($S) : $L", Object.class, value,
                        attribute, attribute, ModelLiterals.literal(fallback));
            } else {
                method.addStatement("$T $N = $T.requireNonNull(values.get($S), $S)", Object.class, value,
                        Objects.class, attribute, "@" + annotation.getSimpleName() + " gives no value for '"
                                + attribute + "'");
            }
            TypeMirror type = member.getReturnType();
            if (type instanceof ArrayType array) {
                String items = "items" + n;
                String converted = "a" + n;
                method.addStatement("$T<?> $N = $N instanceof $T<?> list ? list : $T.of($N)", List.class, items, value,
                        List.class, List.class, value)
                        .addStatement("$T $N = new $T[$N.size()]", TypeName.get(types.erasure(type)), converted,
                                TypeName.get(types.erasure(array.getComponentType())), items)
                        .beginControlFlow("for (int i = 0; i < $N.length; i++)", converted)
                        .addStatement("$N[i] = $L", converted, converted(array.getComponentType(),
                                CodeBlock.of("$N.get(i)", items)))
                        .endControlFlow();
                arguments.add(CodeBlock.of("$N", converted));
            } else {
                arguments.add(converted(type, CodeBlock.of("$N", value)));
            }
            n++;
        }
        return method.addStatement("return new $T($L)", name, CodeBlock.join(arguments, ", ")).build();
    }

    /**
     * {@code type(name)}: the class a tag names, such as {@code int}, {@code java.util.List[]} or
     * {@code com.acme.Outer.Inner}, through the loader of the annotation's implementation.
     */
    private static MethodSpec typeMethod() {
        return MethodSpec.methodBuilder("type")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(ParameterizedTypeName.get(ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class)))
                .addParameter(String.class, "written")
                .addStatement("$T base = written.strip()", String.class)
                .addStatement("int dims = 0")
                .beginControlFlow("while (base.endsWith($S))", "[]")
                .addStatement("dims++")
                .addStatement("base = base.substring(0, base.length() - 2).strip()")
                .endControlFlow()
                .addStatement("$T<?> type = switch (base) {\n$>"
                        + "case \"boolean\" -> boolean.class;\ncase \"byte\" -> byte.class;\n"
                        + "case \"short\" -> short.class;\ncase \"int\" -> int.class;\ncase \"long\" -> long.class;\n"
                        + "case \"char\" -> char.class;\ncase \"float\" -> float.class;\n"
                        + "case \"double\" -> double.class;\ncase \"void\" -> void.class;\n"
                        + "default -> named(base);\n$<}", Class.class)
                .beginControlFlow("for (int i = 0; i < dims; i++)")
                .addStatement("type = $T.newInstance(type, 0).getClass()", Array.class)
                .endControlFlow()
                .addStatement("return type")
                .build();
    }

    /** {@code named(name)}: the class of a source name, a nested class's {@code .} read as {@code $}. */
    private static MethodSpec namedMethod(TypeElement annotation) {
        ClassName name = implementationName(annotation);
        return MethodSpec.methodBuilder("named")
                .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
                .returns(ParameterizedTypeName.get(ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class)))
                .addParameter(String.class, "name")
                .addStatement("$T binary = name", String.class)
                .beginControlFlow("while (true)")
                .beginControlFlow("try")
                .addStatement("return $T.forName(binary, false, $T.class.getClassLoader())", Class.class, name)
                .nextControlFlow("catch ($T e)", ClassNotFoundException.class)
                .addStatement("int dot = binary.lastIndexOf('.')")
                .beginControlFlow("if (dot < 0)")
                .addStatement("throw new $T($S + name, e)", IllegalArgumentException.class, "no class ")
                .endControlFlow()
                .addStatement("binary = binary.substring(0, dot) + '$$' + binary.substring(dot + 1)")
                .endControlFlow()
                .endControlFlow()
                .build();
    }

    /** {@code value}, a plain value, as a value of {@code type}. */
    private CodeBlock converted(TypeMirror type, CodeBlock value) {
        return switch (type.getKind()) {
            case BOOLEAN -> CodeBlock.of("($T) $L", Boolean.class, value);
            case CHAR -> CodeBlock.of("($T) $L", Character.class, value);
            case BYTE -> CodeBlock.of("(($T) $L).byteValue()", Number.class, value);
            case SHORT -> CodeBlock.of("(($T) $L).shortValue()", Number.class, value);
            case INT -> CodeBlock.of("(($T) $L).intValue()", Number.class, value);
            case LONG -> CodeBlock.of("(($T) $L).longValue()", Number.class, value);
            case FLOAT -> CodeBlock.of("(($T) $L).floatValue()", Number.class, value);
            case DOUBLE -> CodeBlock.of("(($T) $L).doubleValue()", Number.class, value);
            default -> {
                TypeElement element = (TypeElement) ((DeclaredType) type).asElement();
                if (element.getQualifiedName().contentEquals("java.lang.Class")) {
                    namesClasses = true;
                    // type(...) returns Class<?>; the member may narrow it (Class<? extends Number>), so cast raw.
                    // of(...) is already annotated @SuppressWarnings({"unchecked", "rawtypes"}).
                    yield CodeBlock.of("($T) type($T.valueOf($L))", Class.class, String.class, value);
                }
                if (element.getKind() == ElementKind.ENUM) {
                    yield CodeBlock.of("$T.valueOf($T.valueOf($L))", ClassName.get(element), String.class, value);
                }
                if (element.getKind() == ElementKind.ANNOTATION_TYPE) {
                    need(element);
                    yield CodeBlock.of("$T.of(($T<$T, $T>) $L)", implementationName(element), Map.class,
                            String.class, Object.class, value);
                }
                yield CodeBlock.of("$T.valueOf($L)", String.class, value);
            }
        };
    }

    private static boolean isAnnotation(TypeMirror type) {
        return type instanceof DeclaredType declared && declared.asElement().getKind() == ElementKind.ANNOTATION_TYPE;
    }

    private static List<ExecutableElement> members(TypeElement annotation) {
        List<ExecutableElement> members = new ArrayList<>();
        for (ExecutableElement method : ElementFilter.methodsIn(annotation.getEnclosedElements())) {
            if (!method.getModifiers().contains(Modifier.STATIC) && method.getParameters().isEmpty()) {
                members.add(method);
            }
        }
        return members;
    }

    // ------------------------------------------------------------------------------------------------
    // The implementation
    // ------------------------------------------------------------------------------------------------

    /**
     * @param annotation an annotation type
     * @return its implementation's source
     */
    JavaFile write(TypeElement annotation) {
        ClassName name = implementationName(annotation);
        ClassName type = ClassName.get(annotation);
        List<ExecutableElement> members = members(annotation);
        TypeSpec.Builder implementation = TypeSpec.classBuilder(name)
                .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
                .addSuperinterface(type)
                .addOriginatingElement(annotation)
                .addJavadoc("A {@link $T} made from a tag, for the specifications PickleFlow generates.\n", type);
        CodeBlock.Builder equals = CodeBlock.builder();
        CodeBlock.Builder hashCode = CodeBlock.builder().addStatement("int hash = 0");
        List<CodeBlock> text = new ArrayList<>();
        for (ExecutableElement member : members) {
            String field = member.getSimpleName().toString();
            TypeMirror memberType = member.getReturnType();
            TypeName memberName = TypeName.get(memberType);
            boolean array = memberType.getKind() == TypeKind.ARRAY;
            implementation.addField(FieldSpec.builder(memberName, field, Modifier.PRIVATE, Modifier.FINAL).build());
            implementation.addMethod(MethodSpec.methodBuilder(field)
                    .addAnnotation(Override.class)
                    .addModifiers(Modifier.PUBLIC)
                    .returns(memberName)
                    .addStatement(array ? "return $N.clone()" : "return $N", field)
                    .build());
            equals.add(" && $L", memberEquals(memberType, field));
            hashCode.addStatement("hash += (127 * $S.hashCode()) ^ $L", field, memberHash(memberType, field));
            text.add(CodeBlock.of("$S + $L", field + "=", array ? CodeBlock.of("$T.toString($N)", Arrays.class, field)
                    : CodeBlock.of("$N", field)));
        }
        MethodSpec.Builder equalsMethod = MethodSpec.methodBuilder("equals")
                .addAnnotation(Override.class)
                .addModifiers(Modifier.PUBLIC)
                .returns(TypeName.BOOLEAN)
                .addParameter(Object.class, "other");
        if (members.isEmpty()) {
            equalsMethod.addStatement("return other instanceof $T", type);
        } else {
            equalsMethod.addStatement("return other instanceof $T that$L", type, equals.build());
        }
        namesClasses = false;
        implementation.addMethod(of(annotation, name));
        if (namesClasses) {
            implementation.addMethod(typeMethod()).addMethod(namedMethod(annotation));
        }
        implementation.addMethod(constructor(members))
                .addMethod(MethodSpec.methodBuilder("annotationType")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(ParameterizedTypeName.get(ClassName.get(Class.class),
                                WildcardTypeName.subtypeOf(Annotation.class)))
                        .addStatement("return $T.class", type)
                        .build())
                .addMethod(equalsMethod.build())
                .addMethod(MethodSpec.methodBuilder("hashCode")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(TypeName.INT)
                        .addCode(hashCode.build())
                        .addStatement("return hash")
                        .build())
                .addMethod(MethodSpec.methodBuilder("toString")
                        .addAnnotation(Override.class)
                        .addModifiers(Modifier.PUBLIC)
                        .returns(String.class)
                        .addStatement("return $S + $L + $S", "@" + annotation.getQualifiedName() + "(",
                                text.isEmpty() ? CodeBlock.of("\"\"") : CodeBlock.join(text, " + \", \" + "), ")")
                        .build());
        return JavaFile.builder(name.packageName(), implementation.build())
                .addFileComment("Generated by PickleFlow; do not edit.")
                .skipJavaLangImports(true)
                .build();
    }

    /** The constructor: each member in order, an array copied, an object checked not to be null. */
    private static MethodSpec constructor(List<ExecutableElement> members) {
        MethodSpec.Builder builder = MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC);
        for (ExecutableElement member : members) {
            String field = member.getSimpleName().toString();
            TypeMirror type = member.getReturnType();
            builder.addParameter(TypeName.get(type), field);
            if (type.getKind() == TypeKind.ARRAY) {
                builder.addStatement("this.$N = $N.clone()", field, field);
            } else if (type.getKind().isPrimitive()) {
                builder.addStatement("this.$N = $N", field, field);
            } else {
                builder.addStatement("this.$N = $T.requireNonNull($N, $S)", field, Objects.class, field, field);
            }
        }
        return builder.build();
    }

    /** Whether {@code that}'s member equals this one, as {@link Annotation#equals} says. */
    private static CodeBlock memberEquals(TypeMirror type, String field) {
        return switch (type.getKind()) {
            case ARRAY -> CodeBlock.of("$T.equals($N, that.$N())", Arrays.class, field, field);
            case FLOAT -> CodeBlock.of("Float.compare($N, that.$N()) == 0", field, field);
            case DOUBLE -> CodeBlock.of("Double.compare($N, that.$N()) == 0", field, field);
            default -> type.getKind().isPrimitive() ? CodeBlock.of("$N == that.$N()", field, field)
                    : CodeBlock.of("$N.equals(that.$N())", field, field);
        };
    }

    /** The member's hash code, as {@link Annotation#hashCode} says. */
    private static CodeBlock memberHash(TypeMirror type, String field) {
        return switch (type.getKind()) {
            case ARRAY -> CodeBlock.of("$T.hashCode($N)", Arrays.class, field);
            case BOOLEAN -> CodeBlock.of("Boolean.hashCode($N)", field);
            case BYTE -> CodeBlock.of("Byte.hashCode($N)", field);
            case SHORT -> CodeBlock.of("Short.hashCode($N)", field);
            case CHAR -> CodeBlock.of("Character.hashCode($N)", field);
            case INT -> CodeBlock.of("Integer.hashCode($N)", field);
            case LONG -> CodeBlock.of("Long.hashCode($N)", field);
            case FLOAT -> CodeBlock.of("Float.hashCode($N)", field);
            case DOUBLE -> CodeBlock.of("Double.hashCode($N)", field);
            default -> CodeBlock.of("$N.hashCode()", field);
        };
    }
}
