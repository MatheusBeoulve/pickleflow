package io.github.pickleflow.platform.api;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * A configurer selected by a query filter on the compilation's glue, without a {@code @Meta} tag.
 *
 * @param order   lower runs first
 * @param filter  the nodes the configurer applies to
 * @param factory makes the configurer of each matching scope, once, when the run builds its tree
 * @since 0.1.0
 */
public record ConfigurerDefinition(int order, GlueFilter filter, Supplier<Configurer> factory) {

    /**
     * @throws NullPointerException if {@code filter} or {@code factory} is {@code null}
     */
    public ConfigurerDefinition {
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(factory, "factory");
    }
}
