package io.pickleflow.platform.api;

import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Function;

/**
 * A {@code @Meta} tag type known to a compilation, with any constraints or policy it declares.
 *
 * @param type     the tag type
 * @param resource the lock a node carrying it takes, if any
 * @param pool     the pool a node carrying it takes a permit of, if any
 * @param policy   the policy of the scenarios it is in effect in, if any
 * @since 0.1.0
 */
public record TagDefinition(TagType type, @Nullable Resource resource, @Nullable Pool pool,
                            @Nullable Policy policy) {

    /**
     * @throws NullPointerException if {@code type} is {@code null}
     */
    public TagDefinition {
        Objects.requireNonNull(type, "type");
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
     * @param factory makes the policy from the tag, its placeholders and expressions resolved
     * @since 0.1.0
     */
    public record Policy(int order, Function<Tag, Middleware> factory) {

        /**
         * @throws NullPointerException if {@code factory} is {@code null}
         */
        public Policy {
            Objects.requireNonNull(factory, "factory");
        }
    }
}
