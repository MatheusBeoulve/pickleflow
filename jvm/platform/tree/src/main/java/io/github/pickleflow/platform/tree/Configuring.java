package io.github.pickleflow.platform.tree;

import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Middleware;
import io.github.pickleflow.platform.tree.internal.ExecutionConfigurationScope;

import java.util.Objects;

/**
 * How a scope runs its configurers: each as an around's middleware that configures the scope, then lets it run, in
 * the lifetime the configurer gave it, if it did. The tree builds every configurer's around so, and
 * a kit that runs configurers as a run does uses it too.
 */
public final class Configuring {

    private Configuring() {}

    /**
     * @param configurer the configurer of a scope
     * @return the middleware running it, then the scope
     */
    public static Middleware middleware(Configurer configurer) {
        Objects.requireNonNull(configurer, "configurer");
        return ExecutionConfigurationScope.middleware(() -> configurer);
    }
}
