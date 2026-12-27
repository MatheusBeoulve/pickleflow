package io.github.pickleflow.glue.model.api;

import io.github.pickleflow.platform.api.GlueFilter;

import java.util.Objects;

/**
 * A hook: an around, or a dialect's before or after hook.
 *
 * @param <C>          what stands for a class
 * @param <M>          what stands for a method
 * @param owner        the class declaring it
 * @param method       its method
 * @param staticMethod whether its method is static
 * @param scope        the nodes it wraps: {@code run}, {@code feature}, {@code rule}, {@code scenario}, or
 *                     {@code step}, each step of a scenario its filter selects
 * @param order        lower runs first, outermost
 * @param bridgeMethod the name generated code calls it by, unique in its class
 * @param filter       the nodes it applies to; {@link GlueFilter#NONE} for a run hook
 * @param reach        what it reaches
 * @param phase        when it runs
 * @param parameter    what its method takes
 * @since 0.1.0
 */
public record Hook<C, M>(C owner, M method, boolean staticMethod, String scope, int order, String bridgeMethod,
                         GlueFilter filter, Reach reach, HookPhase phase, HookParameter parameter) {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public Hook {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(bridgeMethod, "bridgeMethod");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(reach, "reach");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(parameter, "parameter");
    }
}
