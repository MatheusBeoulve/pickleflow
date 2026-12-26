package io.github.pickleflow.platform.api;

import java.util.Objects;

/**
 * Middleware wrapping a node from inside its lifetime, with the name reports show it by and what declared it.
 *
 * @param name       what the around is called in reports, such as the tag query {@code @fraud-check} that selects a
 *                   glue around, the glue method {@code ShopHooks.openBrowser} of one that no query selects, or the tag
 *                   {@code @Mock} whose configurer it runs
 * @param kind       what declared it
 * @param middleware what wraps
 * @since 0.1.0
 */
public record Around(String name, Kind kind, Middleware middleware) {

    /**
     * What declared an around, which reports show it as.
     *
     * @since 0.1.0
     */
    public enum Kind {
        /** A glue around, such as an {@code @Around} method. */
        AROUND,
        /** A configurer, of a tag's {@link ConfiguredBy} or selected by a query. */
        CONFIGURER
    }

    /**
     * Validates the around.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code name} is blank
     */
    public Around {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("an around needs a name");
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(middleware, "middleware");
    }
}
