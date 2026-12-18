package io.pickleflow.platform.api;

import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * A {@code @Meta} tag type known to a compilation, with any constraints or policy it declares.
 *
 * @param type     the tag type
 * @param resource the lock a node carrying it takes, if any
 * @param pool     the pool a node carrying it takes a permit of, if any
 * @param policy   the policy of the scenarios it is in effect in, if any
 * @param configurers the configuration bindings of the tag, in declaration order
 * @since 0.1.0
 */
public record TagDefinition(TagType type, @Nullable Resource resource, @Nullable Pool pool,
                            @Nullable Policy policy, List<ConfigurerBinding> configurers) {

    /**
     * @throws NullPointerException if {@code type}, {@code configurers} or one of its elements is {@code null}
     */
    public TagDefinition {
        Objects.requireNonNull(type, "type");
        configurers = List.copyOf(configurers);
    }

    /**
     * A tag definition without configuration bindings.
     *
     * @param type     the tag type
     * @param resource the lock a node carrying it takes, if any
     * @param pool     the pool a node carrying it takes a permit of, if any
     * @param policy   the policy of the scenarios it is in effect in, if any
     */
    public TagDefinition(TagType type, @Nullable Resource resource, @Nullable Pool pool, @Nullable Policy policy) {
        this(type, resource, pool, policy, List.of());
    }

    /**
     * A shared resource: the {@link Lock} a node carrying the tag takes.
     *
     * @param name            the resource's name, or empty to take it from the tag's {@code value}
     * @param access          how the tag uses it, unless {@code accessAttribute} names an attribute saying it
     * @param accessAttribute an attribute holding {@code READ} or {@code WRITE}, or empty
     * @since 0.1.0
     */
    public record Resource(String name, Lock.Access access, String accessAttribute) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Resource {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(access, "access");
            Objects.requireNonNull(accessAttribute, "accessAttribute");
        }
    }

    /**
     * A group: the {@link Permit} a node carrying the tag takes.
     *
     * @param name the pool's name, or empty to take it from the tag's {@code value}, or else the tag type's name
     * @param size how many permits it has, positive
     * @since 0.1.0
     */
    public record Pool(String name, int size) {

        /**
         * @throws NullPointerException     if {@code name} is {@code null}
         * @throws IllegalArgumentException if {@code size} is not positive
         */
        public Pool {
            Objects.requireNonNull(name, "name");
            if (size < 1) {
                throw new IllegalArgumentException("a pool needs a positive size: " + size);
            }
        }
    }

    /**
     * A policy: middleware wrapping the scenarios the tag is in effect in, from outside, made from the tag.
     *
     * @param order   lower wraps outermost
     * @param filter  the nodes the policy applies to, from its tag and {@code @Where} filter
     * @param factory makes the policy from the tag, its placeholders and expressions resolved
     * @since 0.1.0
     */
    public record Policy(int order, GlueFilter filter, Function<Tag, Middleware> factory) {

        /**
         * @throws NullPointerException if {@code filter} or {@code factory} is {@code null}
         */
        public Policy {
            Objects.requireNonNull(filter, "filter");
            Objects.requireNonNull(factory, "factory");
        }

        /**
         * A policy applying to every node its tag reaches.
         *
         * @param order   lower wraps outermost
         * @param factory makes the policy from the tag, its placeholders and expressions resolved
         */
        public Policy(int order, Function<Tag, Middleware> factory) {
            this(order, GlueFilter.NONE, factory);
        }
    }

    /**
     * A configurer bound to a node's tagged scope.
     *
     * @param order   lower runs first
     * @param filter  the nodes the configurer applies to, from the tag and its {@code @Where} filter
     * @param factory makes the configurer from the tag, its placeholders and expressions resolved
     * @since 0.1.0
     */
    public record ConfigurerBinding(int order, GlueFilter filter, Function<Tag, Configurer> factory) {

        /**
         * @throws NullPointerException if {@code filter} or {@code factory} is {@code null}
         */
        public ConfigurerBinding {
            Objects.requireNonNull(filter, "filter");
            Objects.requireNonNull(factory, "factory");
        }
    }
}
