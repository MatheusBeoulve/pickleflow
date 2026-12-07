package io.pickleflow.processor;

import io.pickleflow.platform.api.Lock;
import io.pickleflow.platform.api.TagDefinition;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.util.Elements;
import java.util.HashMap;
import java.util.Map;

/**
 * The constraints a tag type gives the nodes carrying it, as its {@code @Meta} annotation's own annotations say: a
 * {@link Lock} for {@code @SharedResource}, a {@link io.pickleflow.platform.api.Permit Permit} for {@code @Group}. A tag
 * gives their names when the annotations leave them empty, read before anything runs, so as constants.
 */
final class TagConstraints {

    static final String SHARED_RESOURCE = "io.pickleflow.processor.api.SharedResource";
    static final String GROUP = "io.pickleflow.processor.api.Group";

    private final Elements elements;

    /**
     * @param elements the compilation's elements
     */
    TagConstraints(Elements elements) {
        this.elements = elements;
    }

    /**
     * @param annotation a {@code @Meta} annotation type
     * @return the lock its {@code @SharedResource} gives, if any
     */
    TagDefinition.@Nullable Resource resource(TypeElement annotation) {
        AnnotationMirror sharedResource = annotation(annotation, SHARED_RESOURCE);
        if (sharedResource == null) {
            return null;
        }
        Map<String, Object> declared = values(sharedResource);
        return new TagDefinition.Resource(text(declared.get("value")), Lock.Access.valueOf(text(declared.get("access"))),
                text(declared.get("accessAttribute")));
    }

    /**
     * @param annotation a {@code @Meta} annotation type
     * @return the pool its {@code @Group} gives, if any; none for {@code PARALLEL}
     * @throws IllegalArgumentException with the reason, for a pool of no permit
     */
    TagDefinition.@Nullable Pool pool(TypeElement annotation) {
        AnnotationMirror group = annotation(annotation, GROUP);
        if (group == null) {
            return null;
        }
        Map<String, Object> declared = values(group);
        String name = text(declared.get("value"));
        return switch (text(declared.get("strategy"))) {
            case "PARALLEL" -> null;
            case "POOL" -> {
                int size = declared.get("concurrency") instanceof Integer concurrency ? concurrency : 0;
                if (size < 1) {
                    throw new IllegalArgumentException("@" + annotation.getSimpleName() + " is a pool of " + size
                            + " permits; @Group(strategy = POOL) needs a positive concurrency");
                }
                yield new TagDefinition.Pool(name, size);
            }
            default -> new TagDefinition.Pool(name, 1);
        };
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
}
