package io.github.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * An around: middleware wrapping each lifetime of a scope, inside it.
 *
 * <p>A run around reaching several compilations is listed by each as the same {@link #middleware()} instance, which a
 * run uses once.</p>
 *
 * @param name           its glue method, such as {@code ShopHooks.openBrowser}: what reports call it when no query
 *                       in {@code filter} selects it, and else by that query
 * @param scope          the scope whose lifetimes it wraps: {@code run}, {@code feature}, {@code rule} or
 *                       {@code scenario}
 * @param order          lower wraps outermost
 * @param filter         the nodes it wraps; a run around has none
 * @param featurePackage the package of the features it applies to, or {@code null} for all (see
 *                       {@link ExecutableSpecification}); a run around applies to a run holding one of them
 * @param middleware     what wraps
 * @param glue           the glue classes it runs on, for the run to register
 * @since 0.1.0
 */
public record AroundDefinition(String name, String scope, int order, GlueFilter filter,
                               @Nullable String featurePackage, Middleware middleware, List<Class<?>> glue) {

    /**
     * @throws NullPointerException     if a required component or an element is {@code null}
     * @throws IllegalArgumentException if {@code name} is blank
     */
    public AroundDefinition {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("an around needs a name");
        }
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(middleware, "middleware");
        glue = List.copyOf(glue);
    }
}
