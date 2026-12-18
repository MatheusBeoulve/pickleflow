package io.pickleflow.processor;

import io.pickleflow.gherkin.model.annotation.AnnotationModel;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.processor.GlueReader.Reach;
import io.pickleflow.runtime.binding.JvmProblem;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Compiler-element adapter implementing {@link AnnotationModel} over {@link Elements} and {@link Types}, plus shared
 * annotation-value, visibility, and type helpers for {@link GlueReader} and its collaborators.
 */
final class ElementAnnotations implements AnnotationModel<TypeElement, AnnotationMirror> {

    /** Diagnostic callback for reporting errors tied to an element, with their code. */
    @FunctionalInterface
    interface Diagnostics {

        void report(JvmProblem problem, Element element, String message);
    }

    private final Elements elements;
    private final Types types;

    ElementAnnotations(Elements elements, Types types) {
        this.elements = elements;
        this.types = types;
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
    public String annotationName(AnnotationMirror usage) {
        Element element = usage.getAnnotationType().asElement();
        return element instanceof TypeElement type ? binaryName(type) : usage.getAnnotationType().toString();
    }

    @Override
    public @Nullable TypeElement annotationType(AnnotationMirror usage) {
        return usage.getAnnotationType().getKind() == TypeKind.DECLARED
                && usage.getAnnotationType().asElement() instanceof TypeElement type ? type : null;
    }

    @Override
    public Map<String, Object> annotationValues(AnnotationMirror usage) {
        return values(usage);
    }

    @Override
    public List<AnnotationModel.Member> attributes(TypeElement type) {
        List<ExecutableElement> methods = new ArrayList<>();
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            if (!method.getModifiers().contains(Modifier.STATIC) && method.getParameters().isEmpty()) {
                methods.add(method);
            }
        }
        methods.sort(Comparator.comparing(method -> method.getSimpleName().toString()));
        List<AnnotationModel.Member> members = new ArrayList<>(methods.size());
        String ownerName = binaryName(type);
        for (ExecutableElement method : methods) {
            AnnotationMirror alias = annotation(method, ComposedAnnotations.ALIAS_FOR);
            AnnotationModel.AliasMeta aliasMeta = null;
            if (alias != null) {
                Map<String, Object> aliasValues = values(alias);
                Object aliased = aliasValues.get("annotation");
                String targetAnnotation = aliased instanceof TypeMirror mirror
                        ? mirrorBinaryName(mirror)
                        : (aliased instanceof String s ? s : "");
                String targetAttribute = aliasValues.get("attribute") instanceof String text ? text : "";
                aliasMeta = new AnnotationModel.AliasMeta(targetAnnotation, targetAttribute);
            }
            AnnotationValue defaultValue = method.getDefaultValue();
            String name = method.getSimpleName().toString();
            members.add(new AnnotationModel.Member(
                    name,
                    ownerName + "." + name + "()",
                    defaultValue != null ? plain(defaultValue) : null,
                    defaultValue != null,
                    aliasMeta));
        }
        return members;
    }

    @Override
    public @Nullable Object plainValue(@Nullable Object rawValue) {
        return rawValue instanceof AnnotationValue value ? plain(value) : rawValue;
    }

    @Override
    public List<AnnotationMirror> repeatedAnnotations(AnnotationMirror usage) {
        Object raw = rawValue(usage, "value");
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<AnnotationMirror> nested = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof AnnotationValue value && value.getValue() instanceof AnnotationMirror mirror) {
                nested.add(mirror);
            }
        }
        return nested;
    }

    /** Which features {@code owner} applies to: its {@code @Glue}, its enclosing classes', its package's. */
    Reach reach(TypeElement owner) {
        String visibility = "PROJECT";
        boolean found = false;
        for (Element enclosing = owner; enclosing instanceof TypeElement type && !found;
             enclosing = enclosing.getEnclosingElement()) {
            AnnotationMirror glue = annotation(type, GlueReader.GLUE);
            if (glue != null) {
                visibility = String.valueOf(values(glue).get("visibility"));
                found = true;
            }
        }
        PackageElement pkg = elements.getPackageOf(owner);
        AnnotationMirror packageGlue = pkg != null ? annotation(pkg, GlueReader.GLUE) : null;
        if (!found && packageGlue != null) {
            visibility = String.valueOf(values(packageGlue).get("visibility"));
        }
        return new Reach(visibility, pkg != null ? pkg.getQualifiedName().toString() : "");
    }

    /** Glue the generated code can call: not private, and for an instance method a class a framework constructs. */
    static boolean callable(TypeElement owner, ExecutableElement method, String what, Diagnostics diagnostics) {
        if (method.getModifiers().contains(Modifier.PRIVATE)) {
            diagnostics.report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, method, "a " + what + " method cannot be private");
            return false;
        }
        for (Element enclosing = owner; enclosing instanceof TypeElement type;
             enclosing = enclosing.getEnclosingElement()) {
            if (type.getModifiers().contains(Modifier.PRIVATE)) {
                diagnostics.report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, method,
                        "its class " + type.getSimpleName() + " cannot be private");
                return false;
            }
        }
        if (!method.getModifiers().contains(Modifier.STATIC)) {
            boolean inner = owner.getNestingKind() != NestingKind.TOP_LEVEL
                    && !owner.getModifiers().contains(Modifier.STATIC);
            if (owner.getKind() != ElementKind.CLASS || owner.getModifiers().contains(Modifier.ABSTRACT) || inner) {
                diagnostics.report(JvmProblem.GLUE_METHOD_NOT_CALLABLE, method,
                        "an instance " + what + " method must be in a concrete top-level or "
                        + "static nested class");
                return false;
            }
        }
        return true;
    }

    Map<String, Object> values(AnnotationMirror annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        elements.getElementValuesWithDefaults(annotation).forEach((method, value) ->
                values.put(method.getSimpleName().toString(), plain(value)));
        return values;
    }

    /** The value of an attribute as the compiler gives it: a list of {@link AnnotationValue}s for an array. */
    @Nullable Object rawValue(AnnotationMirror annotation, String name) {
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                : elements.getElementValuesWithDefaults(annotation).entrySet()) {
            if (entry.getKey().getSimpleName().contentEquals(name)) {
                return entry.getValue().getValue();
            }
        }
        return null;
    }

    /** A value as plain data: an enum constant as its name, a class as its type, an array as a list. */
    static Object plain(AnnotationValue value) {
        Object raw = value.getValue();
        if (raw instanceof VariableElement constant) {
            return constant.getSimpleName().toString();
        }
        if (raw instanceof List<?> list) {
            List<Object> items = new ArrayList<>(list.size());
            for (Object item : list) {
                items.add(item instanceof AnnotationValue nested ? plain(nested) : item);
            }
            return items;
        }
        return raw;
    }

    static List<String> strings(@Nullable Object value) {
        List<String> strings = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text) {
                    strings.add(text);
                }
            }
        } else if (value instanceof String text) {
            strings.add(text);
        }
        return strings;
    }

    @Nullable AnnotationMirror annotation(Element element, String type) {
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            Element annElement = annotation.getAnnotationType().asElement();
            if (annElement instanceof TypeElement annType
                    && (binaryName(annType).equals(type) || annType.getQualifiedName().contentEquals(type))) {
                return annotation;
            }
        }
        return null;
    }

    static <E extends Enum<E>> E enumValue(Class<E> type, @Nullable Object value, E fallback) {
        if (value instanceof String name) {
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(name)) {
                    return constant;
                }
            }
        }
        return fallback;
    }

    static boolean isType(TypeMirror type, String name) {
        return erased(type).equals(name);
    }

    boolean sameOrBoxed(TypeMirror converted, TypeMirror wanted) {
        return types.isSameType(boxed(converted), boxed(wanted));
    }

    TypeMirror boxed(TypeMirror type) {
        return type instanceof PrimitiveType primitive ? types.boxedClass(primitive).asType() : type;
    }

    /**
     * A type's name without its type arguments or type annotations, such as {@code java.util.List}, {@code int} or
     * {@code java.lang.String[]} for {@code @Nullable String[]}.
     */
    static String erased(TypeMirror type) {
        return switch (type.getKind()) {
            case DECLARED -> ((TypeElement) ((DeclaredType) type).asElement()).getQualifiedName().toString();
            case ARRAY -> erased(((ArrayType) type).getComponentType()) + "[]";
            case BOOLEAN, BYTE, SHORT, INT, LONG, CHAR, FLOAT, DOUBLE -> type.getKind().name().toLowerCase(Locale.ROOT);
            default -> type.toString();
        };
    }

    static String simpleType(TypeMirror type) {
        if (type.getKind() != TypeKind.DECLARED) {
            return erased(type);
        }
        return ((DeclaredType) type).asElement().getSimpleName().toString();
    }

    /** Whether {@code type} names a type variable anywhere, so generated code cannot write it. */
    static boolean hasTypeVariable(TypeMirror type) {
        return switch (type.getKind()) {
            case TYPEVAR, INTERSECTION, UNION -> true;
            case ARRAY -> hasTypeVariable(((ArrayType) type).getComponentType());
            case WILDCARD -> {
                WildcardType wildcard = (WildcardType) type;
                yield (wildcard.getExtendsBound() != null && hasTypeVariable(wildcard.getExtendsBound()))
                        || (wildcard.getSuperBound() != null && hasTypeVariable(wildcard.getSuperBound()));
            }
            case DECLARED -> ((DeclaredType) type).getTypeArguments().stream()
                    .anyMatch(ElementAnnotations::hasTypeVariable);
            default -> false;
        };
    }

    private String mirrorBinaryName(TypeMirror type) {
        if (type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement element) {
            return binaryName(element);
        }
        return erased(type);
    }
}
