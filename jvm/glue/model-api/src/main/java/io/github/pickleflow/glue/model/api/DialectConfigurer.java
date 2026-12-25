package io.github.pickleflow.glue.model.api;

import java.util.Objects;

/**
 * A configurer a {@link GlueDialect dialect} binds to a class of its glue, as its framework configures a run by that
 * class: it is made with the class, by its public constructor taking a {@link Class}, and configures every scenario.
 *
 * @param implementation the binary name of the configurer class: public, concrete, a
 *                       {@code io.github.pickleflow.platform.api.Configurer}
 * @param order          lower configures first
 * @since 0.1.0
 */
public record DialectConfigurer(String implementation, int order) {

    /**
     * @throws NullPointerException     if {@code implementation} is {@code null}
     * @throws IllegalArgumentException if {@code implementation} is blank
     */
    public DialectConfigurer {
        Objects.requireNonNull(implementation, "implementation");
        if (implementation.isBlank()) {
            throw new IllegalArgumentException("a dialect configurer names its class");
        }
    }
}
