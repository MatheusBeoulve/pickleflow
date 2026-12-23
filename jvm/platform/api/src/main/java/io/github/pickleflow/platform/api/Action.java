package io.github.pickleflow.platform.api;

import io.github.pickleflow.injection.api.Lifetime;

/**
 * What a {@link Leaf} does, such as calling the glue method a step is bound to.
 *
 * @since 0.1.0
 */
@FunctionalInterface
public interface Action {

    /**
     * @param lifetime the leaf's lifetime, or the nearest enclosing one when the leaf opens none; glue and the running
     *                 elements are got from it
     * @throws Throwable when the action fails
     */
    void run(Lifetime lifetime) throws Throwable;
}
