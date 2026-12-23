package io.github.pickleflow.platform.api;

import java.util.Objects;

/**
 * Middleware wrapping a node from inside its lifetime, with the name reports show it by.
 *
 * @param name       what the around is called in reports, such as the glue method {@code ShopHooks.openBrowser} or
 *                   the tag {@code @Mock} whose configurer it runs
 * @param middleware what wraps
 * @since 0.1.0
 */
public record Around(String name, Middleware middleware) {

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
        Objects.requireNonNull(middleware, "middleware");
    }
}
