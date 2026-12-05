package io.pickleflow.gherkin.jvm;

import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.annotation.api.AliasFor;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads {@link TagType}s from loaded annotation classes, by reflection: what a {@link Meta @Meta} annotation (direct,
 * or through a composed annotation with {@link AliasFor @AliasFor} overrides) declares. Results are cached per class.
 *
 * @since 0.1.0
 */
public final class TagTypes {

    private static final ClassValue<TagType> CACHE = new ClassValue<>() {
        @Override
        @SuppressWarnings("unchecked")
        protected TagType computeValue(Class<?> type) {
            return read((Class<? extends Annotation>) type);
        }
    };

    private TagTypes() {}

    /**
     * @param annotationType an annotation type
     * @return whether it carries {@link Meta @Meta}, directly or through a composed annotation
     */
    public static boolean isMeta(Class<? extends Annotation> annotationType) {
        return AnnotationSupport.isMeta(Objects.requireNonNull(annotationType, "annotationType"));
    }

    /**
     * @param annotationType a {@code @Meta} annotation type
     * @return its tag type
     * @throws IllegalArgumentException if it carries no {@code @Meta}, or declares invalid {@code @AliasFor} aliases
     */
    public static TagType of(Class<? extends Annotation> annotationType) {
        if (!isMeta(annotationType)) {
            throw new IllegalArgumentException(annotationType.getName() + " is not a @Meta annotation");
        }
        return ofAnnotation(annotationType);
    }

    /**
     * @param annotationType any annotation type, such as one nested in a tag's attributes
     * @return its tag type: what its {@code @Meta} declares, or, without one, its simple name, every target and no
     *         more
     * @throws IllegalArgumentException if it declares invalid {@code @AliasFor} aliases
     */
    public static TagType ofAnnotation(Class<? extends Annotation> annotationType) {
        try {
            return CACHE.get(Objects.requireNonNull(annotationType, "annotationType"));
        } catch (IllegalStateException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }

    private static TagType read(Class<? extends Annotation> type) {
        Map<String, Object> meta = AnnotationSupport.meta(type);
        String value = meta != null ? (String) meta.getOrDefault("value", "") : "";
        String name = value.isBlank() ? type.getSimpleName() : value.strip();
        List<String> aliases = new ArrayList<>();
        if (meta != null) {
            for (String alias : (String[]) meta.getOrDefault("aliases", new String[0])) {
                if (!alias.isBlank()) {
                    aliases.add(alias.strip());
                }
            }
        }
        List<MetaTarget> targets = meta != null && meta.get("targets") instanceof MetaTarget[] declared
                ? List.of(declared) : List.of(MetaTarget.values());
        List<TagAttribute> attributes = new ArrayList<>();
        for (AnnotationSupport.Attribute attribute : AnnotationSupport.attributes(type)) {
            attributes.add(new TagAttribute(attribute.name(), attributeType(attribute.type()),
                    plain(attribute.defaultValue()), aliases(type, attribute.name())));
        }
        String deprecatedReason = meta != null ? (String) meta.getOrDefault("deprecatedReason", "") : "";
        if (deprecatedReason.isEmpty() && type.isAnnotationPresent(Deprecated.class)) {
            deprecatedReason = "Deprecated";
        }
        return new TagType(type.getName(), name, aliases,
                meta != null ? (String) meta.getOrDefault("description", "") : "", targets,
                meta != null && (Boolean) meta.getOrDefault("repeatable", false),
                deprecatedReason, attributes);
    }

    @SuppressWarnings("unchecked")
    static AttributeType attributeType(Class<?> type) {
        if (type.isArray()) {
            return attributeType(type.getComponentType()).arrayOf();
        }
        if (type.isAnnotation()) {
            return AttributeType.tagOf(type.getSimpleName(), ofAnnotation((Class<? extends Annotation>) type));
        }
        if (type.isEnum()) {
            List<String> constants = new ArrayList<>();
            for (Object constant : type.getEnumConstants()) {
                constants.add(((Enum<?>) constant).name());
            }
            return AttributeType.enumOf(type.getSimpleName(), constants);
        }
        AttributeType.Kind kind;
        if (type == String.class) {
            kind = AttributeType.Kind.STRING;
        } else if (type == Class.class) {
            kind = AttributeType.Kind.CLASS;
        } else if (type == char.class) {
            kind = AttributeType.Kind.CHAR;
        } else if (type == boolean.class) {
            kind = AttributeType.Kind.BOOLEAN;
        } else if (type == byte.class) {
            kind = AttributeType.Kind.BYTE;
        } else if (type == short.class) {
            kind = AttributeType.Kind.SHORT;
        } else if (type == int.class) {
            kind = AttributeType.Kind.INT;
        } else if (type == long.class) {
            kind = AttributeType.Kind.LONG;
        } else if (type == float.class) {
            kind = AttributeType.Kind.FLOAT;
        } else if (type == double.class) {
            kind = AttributeType.Kind.DOUBLE;
        } else {
            throw new IllegalArgumentException("unsupported annotation attribute type " + type.getName());
        }
        return AttributeType.of(kind);
    }

    /** An annotation attribute's value as a plain value (see {@code TagValues}). */
    static @Nullable Object plain(@Nullable Object value) {
        if (value == null) {
            return null;
        }
        if (value.getClass().isArray()) {
            List<Object> items = new ArrayList<>();
            for (int i = 0; i < Array.getLength(value); i++) {
                items.add(Objects.requireNonNull(plain(Array.get(value, i)), "an array holds no null"));
            }
            return List.copyOf(items);
        }
        return switch (value) {
            case Enum<?> constant -> constant.name();
            case Class<?> type -> type.getName();
            case Annotation nested -> {
                Map<String, Object> values = new LinkedHashMap<>();
                AnnotationSupport.toMap(nested)
                        .forEach((name, item) -> values.put(name, Objects.requireNonNull(plain(item), name)));
                yield values;
            }
            default -> value;
        };
    }

    /** The attributes of {@code type} that mirror {@code name} through {@code @AliasFor}, either way. */
    private static List<String> aliases(Class<? extends Annotation> type, String name) {
        Set<String> aliases = new LinkedHashSet<>();
        for (Method method : type.getDeclaredMethods()) {
            AliasFor alias = method.getAnnotation(AliasFor.class);
            if (alias == null || (alias.annotation() != Annotation.class && alias.annotation() != type)) {
                continue;
            }
            if (method.getName().equals(name)) {
                aliases.add(alias.attribute());
            } else if (alias.attribute().equals(name)) {
                aliases.add(method.getName());
            }
        }
        aliases.remove(name);
        return aliases.stream().sorted().toList();
    }
}
