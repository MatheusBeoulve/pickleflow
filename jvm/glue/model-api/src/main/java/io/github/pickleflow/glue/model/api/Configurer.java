package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.platform.api.GlueFilter;

import java.util.Objects;

/**
 * A configurer {@code @ConfiguredBy} names.
 *
 * @param <C>            what stands for a class
 * @param implementation the configurer class
 * @param order          lower configures first
 * @param filter         the nodes it applies to
 * @param takesTag       whether it is made from the tag naming it, by its public constructor taking the tag
 * @since 0.1.0
 */
public record Configurer<C>(C implementation, int order, GlueFilter filter, boolean takesTag) {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public Configurer {
        Objects.requireNonNull(implementation, "implementation");
        Objects.requireNonNull(filter, "filter");
    }
}
