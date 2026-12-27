package io.github.pickleflow.platform.api;

import java.util.Objects;

/**
 * Middleware wrapping a node from inside its lifetime, with the name reports show it by, what declared it, when it
 * runs relative to what it wraps, and its host location when a glue method declared it.
 *
 * @param name       what the around is called in reports, such as the tag query {@code @fraud-check} that selects a
 *                   glue around, the glue method {@code ShopHooks.openBrowser} of one that no query selects, or the tag
 *                   {@code @Mock} whose configurer it runs
 * @param kind       what declared it
 * @param phase      whether it wraps what it surrounds ({@link Phase#AROUND}) or runs {@link Phase#BEFORE} or
 *                   {@link Phase#AFTER} it as a hook
 * @param location   its glue method, as {@link StepDefinition#location()} names one; empty when none
 * @param middleware what wraps
 * @since 0.1.0
 */
public record Around(String name, Kind kind, Phase phase, String location, Middleware middleware) {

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
     * When a glue around runs relative to what it wraps, so reports can show hooks as {@code before} or {@code after}.
     *
     * @since 0.1.0
     */
    public enum Phase {
        /** Wraps what it surrounds, running code both before and after proceeding. */
        AROUND,
        /** Runs before what it wraps, such as Cucumber's {@code @Before} or {@code @BeforeStep}. */
        BEFORE,
        /** Runs after what it wraps, such as Cucumber's {@code @After} or {@code @AfterStep}. */
        AFTER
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
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(middleware, "middleware");
    }

    /**
     * An around wrapping what it surrounds, with no host location.
     *
     * @param name       see the component
     * @param kind       see the component
     * @param middleware see the component
     */
    public Around(String name, Kind kind, Middleware middleware) {
        this(name, kind, Phase.AROUND, "", middleware);
    }
}
