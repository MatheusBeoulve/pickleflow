package io.github.pickleflow.interchange.events;

import java.util.Objects;

/**
 * An around wrapping a planned node from inside its lifetime, as it declares itself before anything runs.
 *
 * @param name     what it is called, such as the tag query selecting it or its glue method
 * @param kind     what declared it
 * @param phase    whether it wraps what it surrounds ({@link AroundPhase#AROUND}) or runs {@link AroundPhase#BEFORE}
 *                 or {@link AroundPhase#AFTER} it as a hook
 * @param location the glue method it runs, as {@link PlanMatch#location()} names one; empty when none
 * @since 0.1.0
 */
public record PlanAround(String name, AroundKind kind, AroundPhase phase, String location) {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code name} is blank
     */
    public PlanAround {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("an around needs a name");
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(location, "location");
    }
}
