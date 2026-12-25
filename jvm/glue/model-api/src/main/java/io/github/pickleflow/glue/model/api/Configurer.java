package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.platform.api.GlueFilter;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * A configurer {@code @ConfiguredBy} names, or a {@link GlueDialect dialect} binds to a class.
 *
 * @param <C>            what stands for a class
 * @param implementation the configurer class
 * @param order          lower configures first
 * @param filter         the nodes it applies to
 * @param takesTag       whether it is made from the tag naming it, by its public constructor taking the tag
 * @param subject        the class a dialect bound it to, which it is made with by its public constructor taking a
 *                       {@link Class}; {@code null} for one {@code @ConfiguredBy} names
 * @since 0.1.0
 */
public record Configurer<C>(C implementation, int order, GlueFilter filter, boolean takesTag, @Nullable C subject) {

    /**
     * @throws NullPointerException     if a required component is {@code null}
     * @throws IllegalArgumentException if it is both made from a tag and bound to a class
     */
    public Configurer {
        Objects.requireNonNull(implementation, "implementation");
        Objects.requireNonNull(filter, "filter");
        if (takesTag && subject != null) {
            throw new IllegalArgumentException("a configurer is made from a tag or with a class, not both");
        }
    }
}
