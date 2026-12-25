package io.github.pickleflow.platform.tree;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.api.Middleware;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * How a scope runs its configurers: each as an around's middleware that configures the scope, then lets it run, on
 * the lifetime the configurer replaced the scope's with, if it did. The tree builds every configurer's around so, and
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
        return middleware(() -> configurer);
    }

    /**
     * @param configurer gives the configurer of a scope each time the scope runs
     * @return the middleware running it, then the scope
     */
    static Middleware middleware(Supplier<Configurer> configurer) {
        return execution -> {
            ExecutionConfigurationScope scope = new ExecutionConfigurationScope(execution);
            try {
                configurer.get().configure(scope);
            } finally {
                scope.finish();
            }
            Lifetime replacement = scope.replacement();
            if (replacement != null) {
                execution.proceed(replacement);
            } else {
                execution.proceed();
            }
        };
    }
}
