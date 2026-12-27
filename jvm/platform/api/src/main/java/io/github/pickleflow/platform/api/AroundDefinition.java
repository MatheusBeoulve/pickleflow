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
 *                       {@code scenario}; or {@code step}, each step of a scenario its filter selects, in the
 *                       scenario's lifetime
 * @param order          lower wraps outermost
 * @param filter         the nodes it wraps; a run around has none
 * @param featurePackage the package of the features it applies to, or {@code null} for all (see
 *                       {@link ExecutableSpecification}); a run around applies to a run holding one of them
 * @param middleware     what wraps
 * @param glue           the glue classes it runs on, for the run to register
 * @param phase          whether the around wraps, or runs before or after what it wraps (see {@link Around#phase()})
 * @param location       its glue method, as {@link StepDefinition#location()} names one; empty when none
 * @since 0.1.0
 */
public record AroundDefinition(String name, String scope, int order, GlueFilter filter,
                               @Nullable String featurePackage, Middleware middleware, List<Class<?>> glue,
                               Around.Phase phase, String location) {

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
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(location, "location");
    }

    /**
     * A definition whose arounds wrap what they surround, with no host location.
     *
     * @param name           see the component
     * @param scope          see the component
     * @param order          see the component
     * @param filter         see the component
     * @param featurePackage see the component
     * @param middleware     see the component
     * @param glue           see the component
     */
    public AroundDefinition(String name, String scope, int order, GlueFilter filter, @Nullable String featurePackage,
                            Middleware middleware, List<Class<?>> glue) {
        this(name, scope, order, filter, featurePackage, middleware, glue, Around.Phase.AROUND, "");
    }
}
