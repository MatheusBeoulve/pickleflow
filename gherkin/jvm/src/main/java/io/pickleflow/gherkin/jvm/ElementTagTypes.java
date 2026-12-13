package io.pickleflow.gherkin.jvm;

import io.pickleflow.gherkin.model.annotation.AnnotationModel;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagTypeReader;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Reads {@link TagType}s from the elements of a compilation, sources and class path alike: what an annotation processor
 * sees. It reads what {@link TagTypes} reads by reflection and {@link ClassFileTagTypes} from class files, by the same
 * rules: a direct {@link Meta @Meta} wins, otherwise the nearest composed annotation carrying one, whose
 * {@link io.pickleflow.annotation.api.AliasFor @AliasFor} attributes override the {@code @Meta} values they name.
 *
 * <pre>{@code
 * ElementTagTypes tagTypes = new ElementTagTypes(processingEnv.getElementUtils());
 * Optional<TagType> retry = tagTypes.tagType(annotationType);
 * }</pre>
 *
 * <p>A reader keeps what it read; it belongs to one compilation round.</p>
 *
 * @since 0.1.0
 */
public final class ElementTagTypes {

    private final Reader reader;

    /**
     * @param elements the compilation's elements
     */
    public ElementTagTypes(Elements elements) {
        this.reader = new Reader(Objects.requireNonNull(elements, "elements"));
    }

    /**
     * @param type an annotation type
     * @return its tag type, or empty when it is no annotation type, carries no {@code @Meta}, or is private
     * @throws IllegalArgumentException if its {@code @Meta} cannot be read, such as an {@code @AliasFor} naming no
     *                                  {@code @Meta} attribute or an attribute of a type a tag cannot hold
     */
    public Optional<TagType> tagType(TypeElement type) {
        Objects.requireNonNull(type, "type");
        if (type.getKind() != ElementKind.ANNOTATION_TYPE || type.getModifiers().contains(Modifier.PRIVATE)
                || !TagTypeReader.isMeta(reader, type)) {
            return Optional.empty();
        }
        try {
            return Optional.of(reader.tagType(type));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(Objects.requireNonNullElse(e.getMessage(), e.toString()), e);
        }
    }

    private static final class Reader implements TagTypeReader.TagAnnotationModel<TypeElement, AnnotationMirror> {

        private final Elements elements;
        private final Map<String, TagType> types = new HashMap<>();

        Reader(Elements elements) {
            this.elements = elements;
        }

        TagType tagType(TypeElement type) {
            String name = binaryName(type);
            TagType known = types.get(name);
            if (known != null) {
                return known;
            }
            TagType read = TagTypeReader.read(this, type, this::tagType);
            types.put(name, read);
            return read;
        }

        @Override
        public String binaryName(TypeElement type) {
            return elements.getBinaryName(type).toString();
        }

        @Override
        public String simpleName(TypeElement type) {
            return type.getSimpleName().toString();
        }

        @Override
        public List<AnnotationMirror> directAnnotations(TypeElement type) {
            return List.copyOf(type.getAnnotationMirrors());
        }

        @Override
        public @Nullable AnnotationMirror directAnnotation(TypeElement type, String fqn) {
            for (AnnotationMirror annotation : type.getAnnotationMirrors()) {
                if (annotationName(annotation).equals(fqn)) {
                    return annotation;
                }
            }
            return null;
        }

        @Override
        public String annotationName(AnnotationMirror usage) {
            Element element = usage.getAnnotationType().asElement();
            return element instanceof TypeElement type ? binaryName(type) : usage.getAnnotationType().toString();
        }

        @Override
        public @Nullable TypeElement annotationType(AnnotationMirror usage) {
            return usage.getAnnotationType().getKind() == TypeKind.DECLARED
                    && usage.getAnnotationType().asElement() instanceof TypeElement type ? type : null;
        }

        /** Its values as plain data, defaults included. */
        @Override
        public Map<String, Object> annotationValues(AnnotationMirror usage) {
            Map<String, Object> values = new LinkedHashMap<>();
            elements.getElementValuesWithDefaults(usage).forEach((method, value) ->
                    values.put(method.getSimpleName().toString(), plain(value.getValue())));
            return values;
        }

        @Override
        public List<AnnotationModel.Member> attributes(TypeElement type) {
            List<ExecutableElement> methods = attributeMethods(type);
            List<AnnotationModel.Member> members = new ArrayList<>(methods.size());
            for (ExecutableElement method : methods) {
                AnnotationModel.AliasMeta alias = null;
                AnnotationMirror aliasFor = annotation(method, ComposedAnnotations.ALIAS_FOR);
                if (aliasFor != null) {
                    Map<String, Object> aliasValues = annotationValues(aliasFor);
                    alias = new AnnotationModel.AliasMeta(
                            aliasValues.get("annotation") instanceof String annotation ? annotation : "",
                            aliasValues.get("attribute") instanceof String attribute ? attribute : "");
                }
                AnnotationValue defaultValue = method.getDefaultValue();
                String name = method.getSimpleName().toString();
                members.add(new AnnotationModel.Member(name, binaryName(type) + "." + name + "()",
                        defaultValue != null ? plain(defaultValue.getValue()) : null, defaultValue != null, alias));
            }
            return members;
        }

        @Override
        public AttributeType attributeType(TypeElement type, AnnotationModel.Member member,
                                           Function<TypeElement, @Nullable TagType> nestedTagType) {
            return attributeType(method(type, member.name()).getReturnType(), nestedTagType);
        }

        @Override
        public @Nullable Object plainValue(@Nullable Object rawValue) {
            return rawValue == null ? null : plain(rawValue);
        }

        @Override
        public boolean isDirectlyDeprecated(TypeElement type) {
            return directAnnotation(type, ComposedAnnotations.DEPRECATED) != null;
        }

        @Override
        public void validateMetaOverrideType(TypeElement type, AnnotationModel.Member member, String targetMetaAttr,
                                             Class<?> expectedType) {
            if (!matches(method(type, member.name()).getReturnType(), expectedType)) {
                throw new IllegalStateException("@AliasFor on " + member.description() + " must return "
                        + expectedType.getName() + " to override @Meta." + targetMetaAttr);
            }
        }

        private boolean matches(TypeMirror type, Class<?> expected) {
            if (expected.isArray()) {
                return type instanceof ArrayType array && matches(array.getComponentType(), expected.getComponentType());
            }
            if (expected.isPrimitive()) {
                return type.getKind().isPrimitive() && type.toString().equals(expected.getName());
            }
            return type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement element
                    && binaryName(element).equals(expected.getName());
        }

        private static List<ExecutableElement> attributeMethods(TypeElement type) {
            List<ExecutableElement> methods = new ArrayList<>();
            for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
                if (!method.getModifiers().contains(Modifier.STATIC) && method.getParameters().isEmpty()) {
                    methods.add(method);
                }
            }
            methods.sort(Comparator.comparing(method -> method.getSimpleName().toString()));
            return methods;
        }

        private static ExecutableElement method(TypeElement type, String name) {
            for (ExecutableElement method : attributeMethods(type)) {
                if (method.getSimpleName().contentEquals(name)) {
                    return method;
                }
            }
            throw new IllegalStateException("Missing attribute method '" + name + "' on " + type);
        }

        private AttributeType attributeType(TypeMirror type, Function<TypeElement, @Nullable TagType> nestedTagType) {
            return switch (type.getKind()) {
                case BOOLEAN -> AttributeType.of(AttributeType.Kind.BOOLEAN);
                case CHAR -> AttributeType.of(AttributeType.Kind.CHAR);
                case BYTE -> AttributeType.of(AttributeType.Kind.BYTE);
                case SHORT -> AttributeType.of(AttributeType.Kind.SHORT);
                case INT -> AttributeType.of(AttributeType.Kind.INT);
                case LONG -> AttributeType.of(AttributeType.Kind.LONG);
                case FLOAT -> AttributeType.of(AttributeType.Kind.FLOAT);
                case DOUBLE -> AttributeType.of(AttributeType.Kind.DOUBLE);
                case ARRAY -> attributeType(((ArrayType) type).getComponentType(), nestedTagType).arrayOf();
                case DECLARED -> declaredType((TypeElement) ((DeclaredType) type).asElement(), nestedTagType);
                default -> throw new IllegalArgumentException("unsupported attribute type " + type);
            };
        }

        private AttributeType declaredType(TypeElement element, Function<TypeElement, @Nullable TagType> nestedTagType) {
            String name = element.getQualifiedName().toString();
            if (name.equals("java.lang.String")) {
                return AttributeType.of(AttributeType.Kind.STRING);
            }
            if (name.equals("java.lang.Class")) {
                return AttributeType.of(AttributeType.Kind.CLASS);
            }
            if (element.getKind() == ElementKind.ENUM) {
                List<String> constants = new ArrayList<>();
                for (Element enclosed : element.getEnclosedElements()) {
                    if (enclosed.getKind() == ElementKind.ENUM_CONSTANT) {
                        constants.add(enclosed.getSimpleName().toString());
                    }
                }
                return AttributeType.enumOf(element.getSimpleName().toString(), constants);
            }
            if (element.getKind() == ElementKind.ANNOTATION_TYPE) {
                return AttributeType.tagOf(element.getSimpleName().toString(),
                        Objects.requireNonNull(nestedTagType.apply(element), name));
            }
            throw new IllegalArgumentException("unsupported attribute type " + name);
        }

        private @Nullable AnnotationMirror annotation(Element element, String fqn) {
            for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
                if (annotationName(annotation).equals(fqn)) {
                    return annotation;
                }
            }
            return null;
        }

        /**
         * A compiler's annotation value as a plain value (see {@code TagValues}): an enum constant as its name, a class as
         * its binary name, an array as a list, a nested annotation as a map of its values, defaults included, by name.
         */
        private Object plain(Object value) {
            // javac's nested annotation is both a mirror and a value whose value is itself: the mirror comes first
            return switch (value) {
                case AnnotationMirror nested -> new LinkedHashMap<>(new TreeMap<>(annotationValues(nested)));
                case AnnotationValue annotationValue -> plain(annotationValue.getValue());
                case VariableElement constant -> constant.getSimpleName().toString();
                case DeclaredType declared when declared.asElement() instanceof TypeElement type -> binaryName(type);
                case TypeMirror type -> type.toString();
                case List<?> list -> {
                    List<Object> items = new ArrayList<>(list.size());
                    for (Object item : list) {
                        items.add(plain(item));
                    }
                    yield List.copyOf(items);
                }
                default -> value;
            };
        }
    }
}
