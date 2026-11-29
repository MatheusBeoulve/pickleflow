package io.pickleflow.gherkin.jvm;

import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.query.QueryTarget;
import io.pickleflow.gherkin.model.tag.EffectiveTags;
import io.pickleflow.gherkin.model.tag.MetaTagException;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.reflect.AnnotationAttributes;

import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Binds tags to instances of their annotation types. The tag's values are read by {@link TagValues}, the rules editors
 * and validation use too; binding only turns those plain values into the annotation (enum constants, classes, nested
 * annotations, arrays), so a tag that checks clean binds.
 *
 * @since 1.0.0
 */
public final class TagBinder {

    private TagBinder() {}

    /**
     * @param type an annotation type, usually a {@code @Meta} one
     * @param tag  a tag of that type
     * @param <A>  the annotation type
     * @return the annotation the tag writes, its omitted attributes at their defaults
     * @throws MetaTagException if the tag gives an attribute the type does not declare, a required attribute is
     *                          missing, a value does not fit, or a class it names cannot be found
     */
    public static <A extends Annotation> A bind(Class<A> type, Tag tag) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(tag, "tag");
        TagType tagType;
        try {
            tagType = TagTypes.ofAnnotation(type);
        } catch (RuntimeException e) {
            throw new MetaTagException("Cannot synthesize @" + type.getSimpleName() + ": " + e.getMessage(), e);
        }
        return synthesize(type, tagType, TagValues.values(tagType, tag));
    }

    /**
     * Binds {@code type} from the nearest of a query target's effective tags named by one of its names; a tag that does
     * not bind counts as absent.
     *
     * @param target a query target
     * @param type   a {@code @Meta} annotation type
     * @param <A>    the annotation type
     * @return the bound annotation, or empty
     */
    public static <A extends Annotation> Optional<A> find(QueryTarget target, Class<A> type) {
        Objects.requireNonNull(target, "target");
        if (!TagTypes.isMeta(Objects.requireNonNull(type, "type"))) {
            return Optional.empty();
        }
        List<String> names = TagTypes.of(type).names();
        for (List<Tag> level : EffectiveTags.levels(target.feature(), target.rule().orElse(null),
                target.scenario().orElse(null))) {
            for (Tag tag : level) {
                if (names.stream().anyMatch(tag::matchesName)) {
                    try {
                        return Optional.of(bind(type, tag));
                    } catch (RuntimeException e) {
                        // a tag that does not bind counts as absent; try the others
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static <A extends Annotation> A synthesize(Class<A> type, TagType tagType, Map<String, Object> plain) {
        AnnotationAttributes attributes = AnnotationAttributes.of(type);
        Map<String, Object> values = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : plain.entrySet()) {
            Class<?> target = attributes.attribute(entry.getKey()).orElseThrow().type();
            try {
                values.put(entry.getKey(), java(entry.getValue(), target));
            } catch (IllegalArgumentException e) {
                throw new MetaTagException("Cannot bind attribute '" + entry.getKey() + "' of tag @" + tagType.name()
                        + " to " + target.getSimpleName() + ": " + e.getMessage(), e);
            }
        }
        try {
            return attributes.synthesize(values);
        } catch (RuntimeException e) {
            throw new MetaTagException("Cannot synthesize @" + tagType.name() + ": " + e.getMessage(), e);
        }
    }

    /** A plain value as the Java value of an attribute of type {@code target}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object java(Object plain, Class<?> target) {
        if (target.isArray()) {
            List<?> items = (List<?>) plain;
            Object array = Array.newInstance(target.getComponentType(), items.size());
            for (int i = 0; i < items.size(); i++) {
                Array.set(array, i, java(Objects.requireNonNull(items.get(i)), target.getComponentType()));
            }
            return array;
        }
        if (target.isAnnotation()) {
            Class<? extends Annotation> nested = (Class<? extends Annotation>) target;
            return synthesize(nested, TagTypes.ofAnnotation(nested), (Map<String, Object>) plain);
        }
        if (target.isEnum()) {
            return Enum.valueOf((Class<? extends Enum>) target, (String) plain);
        }
        if (target == Class.class) {
            String name = (String) plain;
            try {
                ClassLoader loader = Thread.currentThread().getContextClassLoader();
                return Class.forName(name, false, loader != null ? loader : TagBinder.class.getClassLoader());
            } catch (ClassNotFoundException e) {
                throw new IllegalArgumentException("unknown class '" + name + "'", e);
            }
        }
        return plain;
    }
}
