package io.pickleflow.processor;

import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.tag.MetaTagException;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.platform.api.Constraint;
import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.Permit;
import io.pickleflow.processor.GlueReader.TagDeclaration;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.util.Elements;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The constraints a node's own tags give it: a {@link Lock} for a tag whose {@code @Meta} annotation carries
 * {@code @SharedResource}, a {@link Permit} for one carrying {@code @Group}. Their resource and pool names are read at
 * compile time, so the attributes they come from must be written as constants.
 */
final class TagConstraints {

    static final String SHARED_RESOURCE = "io.pickleflow.processor.api.SharedResource";
    static final String GROUP = "io.pickleflow.processor.api.Group";

    private final Elements elements;
    private final Map<String, TagDeclaration> byName = new HashMap<>();
    /** The size each pool was first given, and by which tag, across the compilation's features. */
    private final Map<String, Permit> pools = new HashMap<>();
    private final Map<String, String> poolTags = new HashMap<>();

    /**
     * @param elements the compilation's elements
     * @param tags     the {@code @Meta} annotation types whose tags may constrain
     */
    TagConstraints(Elements elements, List<TagDeclaration> tags) {
        this.elements = elements;
        for (TagDeclaration tag : tags) {
            for (String name : tag.type().names()) {
                byName.putIfAbsent(key(name), tag);
            }
        }
    }

    /**
     * @param tag a tag
     * @return the {@code @Meta} annotation type of the compilation's sources it is written with, if any
     */
    @Nullable TagDeclaration declaration(Tag tag) {
        return byName.get(key(tag.name()));
    }

    /**
     * @param tags a node's own tags
     * @return the constraints they give, in their order
     * @throws IllegalArgumentException with the reason, when a tag's resource or pool cannot be read
     */
    List<Constraint> of(List<Tag> tags) {
        List<Constraint> constraints = new ArrayList<>();
        for (Tag tag : tags) {
            TagDeclaration declaration = byName.get(key(tag.name()));
            if (declaration == null) {
                continue;
            }
            AnnotationMirror sharedResource = annotation(declaration.element(), SHARED_RESOURCE);
            if (sharedResource != null) {
                constraints.add(lock(tag, declaration.type(), sharedResource));
            }
            AnnotationMirror group = annotation(declaration.element(), GROUP);
            if (group != null) {
                Permit permit = permit(tag, declaration.type(), group);
                if (permit != null) {
                    agree(permit, declaration.type());
                    constraints.add(permit);
                }
            }
        }
        return constraints;
    }

    private Lock lock(Tag tag, TagType type, AnnotationMirror sharedResource) {
        Map<String, Object> declared = values(sharedResource);
        String resource = text(declared.get("value"));
        if (resource.isEmpty()) {
            resource = text(constant(tag, type, "value"));
        }
        if (resource.isBlank()) {
            throw new IllegalArgumentException("@" + type.name() + " names no shared resource: give @SharedResource "
                    + "a value, or the tag a value");
        }
        String accessAttribute = text(declared.get("accessAttribute"));
        String access = accessAttribute.isEmpty() ? text(declared.get("access"))
                : text(constant(tag, type, accessAttribute)).toUpperCase(Locale.ROOT);
        try {
            return new Lock(resource, Lock.Access.valueOf(access));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("@" + type.name() + " gives the access '" + access + "', not READ or "
                    + "WRITE", e);
        }
    }

    /** Checks every tag naming a pool gives it one size, which the engine requires of a run. */
    private void agree(Permit permit, TagType type) {
        Permit first = pools.putIfAbsent(permit.pool(), permit);
        if (first == null) {
            poolTags.put(permit.pool(), type.name());
        } else if (first.size() != permit.size()) {
            throw new IllegalArgumentException("@" + type.name() + " gives pool '" + permit.pool() + "' "
                    + permit.size() + (permit.size() == 1 ? " permit" : " permits") + ", but @"
                    + poolTags.get(permit.pool()) + " gave it " + first.size() + "; every @Group naming a pool must "
                    + "give it the same size");
        }
    }

    private @Nullable Permit permit(Tag tag, TagType type, AnnotationMirror group) {
        Map<String, Object> declared = values(group);
        String pool = text(declared.get("value"));
        if (pool.isEmpty() && type.attribute("value").isPresent()) {
            pool = text(constant(tag, type, "value"));
        }
        if (pool.isBlank()) {
            pool = type.name();
        }
        String strategy = text(declared.get("strategy"));
        return switch (strategy) {
            case "PARALLEL" -> null;
            case "POOL" -> {
                int size = declared.get("concurrency") instanceof Integer concurrency ? concurrency : 0;
                if (size < 1) {
                    throw new IllegalArgumentException("@" + type.name() + " is a pool of " + size
                            + " permits; @Group(strategy = POOL) needs a positive concurrency");
                }
                yield new Permit(pool, size);
            }
            default -> new Permit(pool, 1);
        };
    }

    /**
     * The value {@code tag} gives {@code attribute}, else its default; it must be written as a constant.
     */
    private static @Nullable Object constant(Tag tag, TagType type, String attribute) {
        Map<String, Object> values;
        try {
            values = TagValues.values(type, tag);
        } catch (MetaTagException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
        Object value = values.get(attribute);
        if (value == null) {
            value = type.attribute(attribute).map(TagAttribute::defaultValue).orElse(null);
        }
        if (value instanceof String text && !ValueSyntax.DEFAULT.find(text).isEmpty()) {
            throw new IllegalArgumentException("@" + type.name() + "'s attribute '" + attribute + "' is read when "
                    + "compiling, so it must be a constant, not '" + text + "'");
        }
        return value;
    }

    private Map<String, Object> values(AnnotationMirror annotation) {
        Map<String, Object> values = new HashMap<>();
        elements.getElementValuesWithDefaults(annotation).forEach((method, value) ->
                values.put(method.getSimpleName().toString(), plain(value)));
        return values;
    }

    private static Object plain(AnnotationValue value) {
        return value.getValue() instanceof VariableElement constant ? constant.getSimpleName().toString()
                : value.getValue();
    }

    private static @Nullable AnnotationMirror annotation(TypeElement element, String type) {
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            if (((TypeElement) annotation.getAnnotationType().asElement()).getQualifiedName().contentEquals(type)) {
                return annotation;
            }
        }
        return null;
    }

    private static String text(@Nullable Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String key(String name) {
        return (name.startsWith("@") ? name.substring(1) : name).toLowerCase(Locale.ROOT);
    }
}
