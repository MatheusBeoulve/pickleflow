package io.pickleflow.processor;

import com.palantir.javapoet.ArrayTypeName;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.WildcardTypeName;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.Word;
import io.pickleflow.gherkin.model.tag.AttributeType;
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
import javax.lang.model.util.Elements;
import java.lang.annotation.Annotation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The classes implementing tag annotations, so that generated code constructs a tag as an instance of its annotation
 * without reflection: {@code Retry__Tag implements Retry}, in the annotation's package, with the members, equality,
 * hash code and text {@link Annotation} specifies.
 */
final class TagImplementations {

    private final Elements elements;
    private final Set<TypeElement> needed = new LinkedHashSet<>();

    TagImplementations(Elements elements) {
        this.elements = elements;
    }

    /**
     * @return the annotation types whose implementations the instances made so far construct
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
     * An expression constructing {@code annotation}'s implementation with a tag's values.
     *
     * @param annotation the annotation type
     * @param type       its tag type, for the attributes' defaults and nested types
     * @param values     the values the tag gives, as plain data, by attribute name
     * @param dynamic    how to read a value written as a placeholder or expression when the tag is used, given its
     *                   text and the member's type; {@code null} when such values cannot be read
     * @return the expression
     * @throws IllegalArgumentException with the reason, when a value cannot be written or is missing
     */
    CodeBlock instance(TypeElement annotation, TagType type, Map<String, Object> values, @Nullable Dynamic dynamic) {
        needed.add(annotation);
        List<CodeBlock> arguments = new ArrayList<>();
        for (ExecutableElement member : members(annotation)) {
            String name = member.getSimpleName().toString();
            TagAttribute attribute = type.attribute(name).orElse(null);
            Object value = values.get(name);
            if (value == null && attribute != null) {
                for (String alias : attribute.aliases()) {
                    value = value != null ? value : values.get(alias);
                }
                value = value != null ? value : attribute.defaultValue();
            }
            if (value == null) {
                throw new IllegalArgumentException("@" + type.name() + " gives no value for '" + name + "'");
            }
            arguments.add(value(member.getReturnType(), value, attribute != null ? attribute.type() : null, dynamic,
                    "@" + type.name() + "'s '" + name + "'"));
        }
        return CodeBlock.of("new $T($L)", implementationName(annotation), CodeBlock.join(arguments, ", "));
    }

    /** Reads a value written as a placeholder or expression, when the tag is used. */
    @FunctionalInterface
    interface Dynamic {
        /**
         * @param raw  the value as written
         * @param type the member's type: a primitive, {@code String} or enum
         * @return an expression of the value, of that type
         */
        CodeBlock read(String raw, TypeMirror type);
    }

    private CodeBlock value(TypeMirror type, Object value, @Nullable AttributeType attribute,
                            @Nullable Dynamic dynamic, String what) {
        if (value instanceof String text && !ValueSyntax.DEFAULT.find(text).isEmpty()
                && type.getKind() != TypeKind.ARRAY && !isAnnotation(type) && !isClass(type)) {
            if (dynamic == null) {
                throw new IllegalArgumentException(what + " is read when compiling, so it must be a constant, not '"
                        + text + "'");
            }
            return dynamic.read(text, type);
        }
        if (type instanceof ArrayType array) {
            List<?> items = value instanceof List<?> list ? list : List.of(value);
            List<CodeBlock> elements = new ArrayList<>();
            for (Object item : items) {
                // an array's attribute type keeps its elements' nested tag type
                elements.add(value(array.getComponentType(), item, attribute, dynamic, what));
            }
            return CodeBlock.of("new $T {$L}", TypeName.get(type), CodeBlock.join(elements, ", "));
        }
        String text = value instanceof Word word ? word.text() : String.valueOf(value);
        return switch (type.getKind()) {
            case BOOLEAN -> CodeBlock.of("$L", Boolean.parseBoolean(text));
            case BYTE -> CodeBlock.of("(byte) $L", number(value, what).intValue());
            case SHORT -> CodeBlock.of("(short) $L", number(value, what).intValue());
            case INT -> CodeBlock.of("$L", number(value, what).intValue());
            case LONG -> CodeBlock.of("$LL", number(value, what).longValue());
            case FLOAT -> CodeBlock.of("$Lf", number(value, what).floatValue());
            case DOUBLE -> CodeBlock.of("$Ld", number(value, what).doubleValue());
            case CHAR -> {
                if (text.length() != 1) {
                    throw new IllegalArgumentException(what + " takes one character, not '" + text + "'");
                }
                // a number, not a '\\uXXXX' literal, which javac decodes before parsing: '\\u0027' would be '''
                yield CodeBlock.of("(char) $L", (int) text.charAt(0));
            }
            case DECLARED -> declared((DeclaredType) type, value, text, attribute, dynamic, what);
            default -> throw new IllegalArgumentException(what + " has a type PickleFlow cannot write: " + type);
        };
    }

    private CodeBlock declared(DeclaredType type, Object value, String text, @Nullable AttributeType attribute,
                               @Nullable Dynamic dynamic, String what) {
        TypeElement element = (TypeElement) type.asElement();
        if (element.getQualifiedName().contentEquals("java.lang.String")) {
            return CodeBlock.of("$S", text);
        }
        if (element.getQualifiedName().contentEquals("java.lang.Class")) {
            return classLiteral(text, what);
        }
        if (element.getKind() == ElementKind.ENUM) {
            String constant = text.substring(text.lastIndexOf('.') + 1);
            boolean known = element.getEnclosedElements().stream().anyMatch(enclosed ->
                    enclosed.getKind() == ElementKind.ENUM_CONSTANT && enclosed.getSimpleName().contentEquals(constant));
            if (!known) {
                throw new IllegalArgumentException(what + " is no constant of " + element.getSimpleName() + ": "
                        + text);
            }
            return CodeBlock.of("$T.$L", ClassName.get(element), constant);
        }
        if (element.getKind() == ElementKind.ANNOTATION_TYPE && value instanceof Map<?, ?> map) {
            TagType nested = attribute != null ? attribute.nested() : null;
            if (nested == null) {
                throw new IllegalArgumentException(what + " is an annotation PickleFlow does not know");
            }
            LinkedHashMap<String, Object> values = new LinkedHashMap<>();
            map.forEach((key, item) -> values.put(String.valueOf(key), item));
            return instance(element, nested, values, dynamic);
        }
        throw new IllegalArgumentException(what + " cannot be " + value);
    }

    private CodeBlock classLiteral(String text, String what) {
        String base = text.strip();
        int dims = 0;
        while (base.endsWith("[]")) {
            dims++;
            base = base.substring(0, base.length() - 2).stripTrailing();
        }
        TypeName element = dims == 0 && "void".equals(base) ? TypeName.VOID : switch (base) {
            case "boolean" -> TypeName.BOOLEAN;
            case "byte" -> TypeName.BYTE;
            case "short" -> TypeName.SHORT;
            case "int" -> TypeName.INT;
            case "long" -> TypeName.LONG;
            case "char" -> TypeName.CHAR;
            case "float" -> TypeName.FLOAT;
            case "double" -> TypeName.DOUBLE;
            default -> {
                TypeElement named = elements.getTypeElement(base.replace('$', '.'));
                if (named == null) {
                    throw new IllegalArgumentException(what + " names no class the compilation knows: " + text);
                }
                yield ClassName.get(named);
            }
        };
        for (int i = 0; i < dims; i++) {
            element = ArrayTypeName.of(element);
        }
        return CodeBlock.of("$T.class", element);
    }

    private static Number number(Object value, String what) {
        if (value instanceof Number number) {
            return number;
        }
        try {
            return new BigDecimal(String.valueOf(value));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " takes a number, not '" + value + "'", e);
        }
    }

    private static boolean isAnnotation(TypeMirror type) {
        return type instanceof DeclaredType declared && declared.asElement().getKind() == ElementKind.ANNOTATION_TYPE;
    }

    private static boolean isClass(TypeMirror type) {
        return type instanceof DeclaredType declared
                && ((TypeElement) declared.asElement()).getQualifiedName().contentEquals("java.lang.Class");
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
