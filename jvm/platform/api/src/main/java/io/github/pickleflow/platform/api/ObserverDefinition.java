package io.github.pickleflow.platform.api;

import io.github.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * An observer of the run's events. One reaching several compilations is listed by each as the same
 * {@link #observer()} instance, which a run uses once.
 *
 * @param order          lower observes first
 * @param featurePackage the package of the features it applies to, or {@code null} for all (see
 *                       {@link ExecutableSpecification}): it observes a run holding one of them
 * @param observer       makes its listener from the run's lifetime once it opens
 * @param glue           the glue classes it runs on, for the run to register
 * @since 0.1.0
 */
public record ObserverDefinition(int order, @Nullable String featurePackage,
                                 Function<Lifetime, EventListener> observer, List<Class<?>> glue) {

    /**
     * @throws NullPointerException if a required component or an element is {@code null}
     */
    public ObserverDefinition {
        Objects.requireNonNull(observer, "observer");
        glue = List.copyOf(glue);
    }
}
