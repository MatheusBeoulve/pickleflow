package io.pickleflow.platform.api;

import io.pickleflow.injection.api.Lifetime;

import java.util.List;
import java.util.function.Function;

/**
 * The run-wide hooks of a compilation, as the processor generates them: at most one implementation per compilation,
 * written when that compilation generates {@link ExecutableSpecification}s and has run hooks, listed for
 * {@link java.util.ServiceLoader}. The runtime wraps the run's children in the arounds, inside the run's lifetime, and
 * makes the observers' listeners from that lifetime; that lifetime holds the run's {@link Resolver}.
 *
 * <p>A hook reaching several compilations is listed by each of them as the same instance, which a run uses once.</p>
 *
 * @since 0.1.0
 */
public interface RunHooks {

    /**
     * @return the middleware wrapping the run's children, outermost first
     */
    List<Middleware> arounds();

    /**
     * @return the factories of the listeners observing the run, each given the run's lifetime once it opens, in the
     *         order they receive an event
     */
    List<Function<Lifetime, EventListener>> observers();

    /**
     * @return the glue classes the hooks run on, for the run to add to its
     *         {@link io.pickleflow.injection.api.ObjectContainer}
     */
    List<Class<?>> glue();
}
