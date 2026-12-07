package io.pickleflow.platform.api;

import io.pickleflow.injection.api.Lifetime;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * The run-wide hooks of a compilation, as the processor generates them: at most one implementation per compilation,
 * written when that compilation generates {@link ExecutableSpecification}s and has run hooks, listed for
 * {@link java.util.ServiceLoader}. The runtime wraps the run's children in the arounds, inside the run's lifetime, and
 * makes the observers' listeners from that lifetime; that lifetime holds the run's {@link Resolver}.
 *
 * <p>A hook reaching several compilations is listed by each of them as the same instance, which a run uses once;
 * hooks across compilations are sorted by their {@link Ordered#order() order}.</p>
 *
 * @since 0.1.0
 */
public interface RunHooks {

    /**
     * A hook with its order: lower wraps outermost (arounds) or observes first (observers).
     *
     * @param <T>   the hook type
     * @param value the hook instance
     * @param order lower wraps outermost or observes first
     */
    record Ordered<T>(T value, int order) {

        /**
         * @throws NullPointerException if {@code value} is {@code null}
         */
        public Ordered {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * @return the middleware wrapping the run's children, with their orders
     */
    List<Ordered<Middleware>> arounds();

    /**
     * @return the factories of the listeners observing the run, each given the run's lifetime once it opens, with their
     *         orders
     */
    List<Ordered<Function<Lifetime, EventListener>>> observers();

    /**
     * @return the glue classes the hooks run on, for the run to add to its
     *         {@link io.pickleflow.injection.api.ObjectContainer}
     */
    List<Class<?>> glue();
}
