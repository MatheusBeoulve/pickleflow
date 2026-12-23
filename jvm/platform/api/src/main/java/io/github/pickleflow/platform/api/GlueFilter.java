package io.github.pickleflow.platform.api;

import io.github.pickleflow.gherkin.model.tag.TagType;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The nodes glue applies to, from {@code @Where} and {@code @Meta} tag annotations on its method, its classes and its
 * package: those matching every query and carrying a tag of every condition. No query and no condition: every node.
 *
 * @param queries    Query Language expressions, such as {@code @Smoke and not @Slow}
 * @param conditions tags the node must carry
 * @since 0.1.0
 */
public record GlueFilter(List<String> queries, List<TagCondition> conditions) {

    /** Applies to every node. */
    public static final GlueFilter NONE = new GlueFilter(List.of(), List.of());

    /**
     * @throws NullPointerException if a component or element is {@code null}
     */
    public GlueFilter {
        queries = List.copyOf(queries);
        conditions = List.copyOf(conditions);
    }

    /**
     * A tag a node must carry, named by any of its type's names, with these attribute values (a tag leaving one out
     * matching its default).
     *
     * @param type       the tag's type
     * @param attributes the values it must have, as plain data, by attribute name
     * @since 0.1.0
     */
    public record TagCondition(TagType type, Map<String, Object> attributes) {

        /**
         * @throws NullPointerException if a component, key or value is {@code null}
         */
        public TagCondition {
            Objects.requireNonNull(type, "type");
            attributes = Map.copyOf(attributes);
        }
    }
}
