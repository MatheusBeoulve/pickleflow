package io.github.pickleflow.glue.model.api;

import java.util.Objects;

/**
 * An observer of the run's events.
 *
 * @param <C>          what stands for a class
 * @param <M>          what stands for a method
 * @param owner        the class declaring it
 * @param method       its method
 * @param staticMethod whether its method is static
 * @param event        the type of the events it observes
 * @param order        lower observes first
 * @param bridgeMethod the name generated code calls it by, unique in its class
 * @param reach        what it reaches
 * @since 0.1.0
 */
public record Observer<C, M>(C owner, M method, boolean staticMethod, JvmType event, int order, String bridgeMethod,
                             Reach reach) {

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public Observer {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(bridgeMethod, "bridgeMethod");
        Objects.requireNonNull(reach, "reach");
    }
}
