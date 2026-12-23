package io.github.pickleflow.glue.model.api;

import java.util.Objects;

/**
 * What a hook method takes.
 *
 * @since 0.1.0
 */
public sealed interface HookParameter {

    /** Nothing. */
    record None() implements HookParameter {}

    /** The run it wraps, an {@code io.github.pickleflow.platform.api.Execution}. */
    record ExecutionParameter() implements HookParameter {}

    /**
     * What a static adapter method makes of the run it wraps.
     *
     * @param adapterClass     the binary name of the class declaring the adapter
     * @param adapterMethod    the adapter's name
     * @param receivesFailure  whether the adapter is also given the failure of what the hook wraps, if any
     */
    record Adapted(String adapterClass, String adapterMethod, boolean receivesFailure) implements HookParameter {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Adapted {
            Objects.requireNonNull(adapterClass, "adapterClass");
            Objects.requireNonNull(adapterMethod, "adapterMethod");
        }
    }
}
