package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.platform.api.GlueFilter;

import java.util.Objects;

/**
 * The policy a tag type declares with {@code @PolicyBy}.
 *
 * @param <C>        what stands for a class
 * @param middleware the middleware class, made from the tag
 * @param order      lower wraps first, outermost
 * @param filter     the nodes it applies to
 * @since 0.1.0
 */
public record Policy<C>(C middleware, int order, GlueFilter filter) {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public Policy {
        Objects.requireNonNull(middleware, "middleware");
        Objects.requireNonNull(filter, "filter");
    }
}
