package io.pickleflow.processor;

import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.reflect.api.AliasFor;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads the {@link TagType} of an annotation type at compile time, with the same rules as the reflection and class
 * file readers ({@code TagTypeReaderContract}): its own {@code @Meta}, else the nearest composed annotation's with its
 * {@code @AliasFor(annotation = Meta.class)} overrides, attributes in name order with plain default values, and
 * {@code @AliasFor} attributes mirroring each other.
 */
final class TagTypeElements {

    private static final String META = Meta.class.getCanonicalName();
    private static final String ALIAS_FOR = AliasFor.class.getCanonicalName();
    private static final Set<String> NOT_CARRIERS = Set.of(Deprecated.class.getCanonicalName(),
            FunctionalInterface.class.getCanonicalName(), SafeVarargs.class.getCanonicalName());

    private final Elements elements;
    private final Map<String, TagType> types = new HashMap<>();

    TagTypeElements(Elements elements) {
        this.elements = Objects.requireNonNull(elements, "elements");
    }

    /**
     * @param type an annotation type
     * @return its tag type; an annotation type without {@code @Meta} reads as a plain nested tag type
     * @throws IllegalArgumentException if an attribute has a type tags cannot hold
     */
    TagType read(TypeElement type) {
        String id = elements.getBinaryName(type).toString();
        TagType known = types.get(id);
        if (known != null) {
            return known;
        }
        @Nullable Map<String, Object> meta = meta(type, new HashSet<>());
        String value = meta != null ? (String) meta.getOrDefault("value", "") : "";
        String name = value.isBlank() ? type.getSimpleName().toString() : value.strip();
        List<String> aliases = new ArrayList<>();
        List<MetaTarget> targets = new ArrayList<>();
        if (meta != null) {
            for (Object alias : list(meta.get("aliases"))) {
                if (!((String) alias).isBlank()) {
                    aliases.add(((String) alias).strip());
                }
            }
            for (Object target : list(meta.get("targets"))) {
                targets.add(MetaTarget.valueOf(((VariableElement) target).getSimpleName().toString()));
            }
        } else {
            targets.addAll(List.of(MetaTarget.values()));
        }
        List<ExecutableElement> methods = new ArrayList<>(ElementFilter.methodsIn(type.getEnclosedElements()));
        methods.sort(Comparator.comparing(method -> method.getSimpleName().toString()));
        List<TagAttribute> attributes = new ArrayList<>(methods.size());
        for (ExecutableElement method : methods) {
            String attribute = method.getSimpleName().toString();
            @Nullable AnnotationValue defaultValue = method.getDefaultValue();
            attributes.add(new TagAttribute(attribute, attributeType(method.getReturnType()),
                    defaultValue != null ? plain(defaultValue.getValue()) : null, aliases(type, methods, attribute)));
        }
        TagType tagType = new TagType(id, name, aliases,
                meta != null ? (String) meta.getOrDefault("description", "") : "", targets,
                meta != null && (Boolean) meta.getOrDefault("repeatable", false),
                meta != null ? (String) meta.getOrDefault("deprecatedReason", "") : "", attributes);
        types.put(id, tagType);
        return tagType;
    }

    /**
     * The {@code @Meta} values of {@code type}: its own {@code @Meta}, else the nearest composed annotation's, with that
     * annotation's {@code @AliasFor} overrides applied; {@code null} when it carries none.
     */
    private @Nullable Map<String, Object> meta(TypeElement type, Set<String> visiting) {
        @Nullable AnnotationMirror direct = mirror(type, META);
        if (direct != null) {
            return values(direct);
        }
        if (!visiting.add(type.getQualifiedName().toString())) {
            return null;
        }
        @Nullable Map<String, Object> nearest = null;
        int nearestDepth = Integer.MAX_VALUE;
        for (AnnotationMirror carrier : type.getAnnotationMirrors()) {
            TypeElement carrierType = (TypeElement) carrier.getAnnotationType().asElement();
            if (isBuiltIn(carrierType)) {
                continue;
            }
            int depth = depth(carrierType, new HashSet<>(visiting));
            if (depth < nearestDepth) {
                @Nullable Map<String, Object> merged = meta(carrierType, new HashSet<>(visiting));
                if (merged != null) {
                    nearestDepth = depth;
                    nearest = override(new LinkedHashMap<>(merged), carrierType, carrier);
                }
            }
        }
        return nearest;
    }

    /** Meta-annotation hops from {@code type} to a {@code @Meta}; {@code MAX_VALUE} when there is none. */
    private int depth(TypeElement type, Set<String> visiting) {
        if (mirror(type, META) != null) {
            return 0;
        }
        if (!visiting.add(type.getQualifiedName().toString())) {
            return Integer.MAX_VALUE;
        }
        int best = Integer.MAX_VALUE;
        for (AnnotationMirror carrier : type.getAnnotationMirrors()) {
            TypeElement carrierType = (TypeElement) carrier.getAnnotationType().asElement();
            if (!isBuiltIn(carrierType)) {
                int below = depth(carrierType, visiting);
                if (below != Integer.MAX_VALUE) {
                    best = Math.min(best, below + 1);
                }
            }
        }
        return best;
    }

    /** Applies the {@code @AliasFor(annotation = Meta.class)} attributes of a composed annotation's use. */
    private Map<String, Object> override(Map<String, Object> meta, TypeElement composed, AnnotationMirror use) {
        Map<String, Object> given = values(use);
        for (ExecutableElement method : ElementFilter.methodsIn(composed.getEnclosedElements())) {
            @Nullable AnnotationMirror alias = mirror(method, ALIAS_FOR);
            if (alias == null) {
                continue;
            }
            Map<String, Object> aliasValues = values(alias);
            String attribute = method.getSimpleName().toString();
            if (aliasValues.get("annotation") instanceof DeclaredType target
                    && META.equals(((TypeElement) target.asElement()).getQualifiedName().toString())
                    && given.containsKey(attribute)) {
                String metaAttribute = (String) aliasValues.getOrDefault("attribute", "");
                meta.put(metaAttribute.isEmpty() ? attribute : metaAttribute, given.get(attribute));
            }
        }
        return meta;
    }

    /** The attributes of {@code type} that mirror {@code name} through {@code @AliasFor}, either way. */
    private List<String> aliases(TypeElement type, List<ExecutableElement> methods, String name) {
        Set<String> aliases = new LinkedHashSet<>();
        for (ExecutableElement method : methods) {
            @Nullable AnnotationMirror alias = mirror(method, ALIAS_FOR);
            if (alias == null) {
                continue;
            }
            Map<String, Object> values = values(alias);
            String target = values.get("annotation") instanceof DeclaredType declared
                    ? ((TypeElement) declared.asElement()).getQualifiedName().toString()
                    : "";
            boolean intra = target.isEmpty() || target.equals("java.lang.annotation.Annotation")
                    || target.equals(type.getQualifiedName().toString());
            if (!intra) {
                continue;
            }
            String attribute = (String) values.getOrDefault("attribute", "");
            if (method.getSimpleName().contentEquals(name)) {
                aliases.add(attribute);
            } else if (attribute.equals(name)) {
                aliases.add(method.getSimpleName().toString());
            }
        }
        aliases.remove(name);
        aliases.remove("");
        return aliases.stream().sorted().toList();
    }

    private AttributeType attributeType(TypeMirror type) {
        return switch (type.getKind()) {
            case ARRAY -> attributeType(((ArrayType) type).getComponentType()).arrayOf();
            case BOOLEAN -> AttributeType.of(AttributeType.Kind.BOOLEAN);
            case CHAR -> AttributeType.of(AttributeType.Kind.CHAR);
            case BYTE -> AttributeType.of(AttributeType.Kind.BYTE);
            case SHORT -> AttributeType.of(AttributeType.Kind.SHORT);
            case INT -> AttributeType.of(AttributeType.Kind.INT);
            case LONG -> AttributeType.of(AttributeType.Kind.LONG);
            case FLOAT -> AttributeType.of(AttributeType.Kind.FLOAT);
            case DOUBLE -> AttributeType.of(AttributeType.Kind.DOUBLE);
            case DECLARED -> declaredType((TypeElement) ((DeclaredType) type).asElement());
            default -> throw new IllegalArgumentException("unsupported attribute type " + type);
        };
    }

    private AttributeType declaredType(TypeElement type) {
        String name = type.getQualifiedName().toString();
        if (name.equals("java.lang.String")) {
            return AttributeType.of(AttributeType.Kind.STRING);
        }
        if (name.equals("java.lang.Class")) {
            return AttributeType.of(AttributeType.Kind.CLASS);
        }
        if (type.getKind() == ElementKind.ENUM) {
            List<String> constants = new ArrayList<>();
            for (Element constant : type.getEnclosedElements()) {
                if (constant.getKind() == ElementKind.ENUM_CONSTANT) {
                    constants.add(constant.getSimpleName().toString());
                }
            }
            return AttributeType.enumOf(type.getSimpleName().toString(), constants);
        }
        if (type.getKind() == ElementKind.ANNOTATION_TYPE) {
            return AttributeType.tagOf(type.getSimpleName().toString(), read(type));
        }
        throw new IllegalArgumentException("unsupported attribute type " + name);
    }

    /** An annotation value as a plain value (see {@code TagValues}). */
    private Object plain(Object value) {
        return switch (value) {
            case List<?> items -> {
                List<Object> plain = new ArrayList<>(items.size());
                for (Object item : items) {
                    plain.add(plain(((AnnotationValue) item).getValue()));
                }
                yield List.copyOf(plain);
            }
            case VariableElement constant -> constant.getSimpleName().toString();
            case DeclaredType type -> elements.getBinaryName((TypeElement) type.asElement()).toString();
            case TypeMirror type -> type.toString();
            case AnnotationMirror nested -> {
                Map<String, Object> values = new LinkedHashMap<>();
                List<Map.Entry<String, Object>> entries = new ArrayList<>(values(nested).entrySet());
                entries.sort(Map.Entry.comparingByKey());
                for (Map.Entry<String, Object> entry : entries) {
                    values.put(entry.getKey(), plain(entry.getValue()));
                }
                yield values;
            }
            default -> value;
        };
    }

    /** The values of {@code annotation}, defaults included, by attribute name; raw {@link AnnotationValue} values. */
    private Map<String, Object> values(AnnotationMirror annotation) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                : elements.getElementValuesWithDefaults(annotation).entrySet()) {
            values.put(entry.getKey().getSimpleName().toString(), entry.getValue().getValue());
        }
        return values;
    }

    private static List<?> list(@Nullable Object value) {
        if (value == null) {
            return List.of();
        }
        List<Object> raw = new ArrayList<>();
        for (Object item : (List<?>) value) {
            raw.add(((AnnotationValue) item).getValue());
        }
        return raw;
    }

    private static @Nullable AnnotationMirror mirror(Element element, String annotation) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            if (((TypeElement) mirror.getAnnotationType().asElement()).getQualifiedName().contentEquals(annotation)) {
                return mirror;
            }
        }
        return null;
    }

    private static boolean isBuiltIn(TypeElement type) {
        String name = type.getQualifiedName().toString();
        return name.startsWith("java.lang.annotation.") || NOT_CARRIERS.contains(name);
    }
}
