package io.pickleflow.processor.api;

import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Suite;

/**
 * Service provider interface for compiled glue: the data the runtime builds the specification tree with
 * ({@link #definition()}), and the wiring the glue applies to that tree itself ({@link #wire}, {@link #subscribe}).
 */
public interface GlueProvider {

    /**
     * @return parameter types, {@code @Meta @Group} tags, and steps contributed by this provider
     */
    GlueDefinition definition();

    /**
     * Applies this provider's {@link Around} methods of {@code scope} to {@code suite}, the tree node the runtime built
     * for that scope: {@code SUITE}, {@code FEATURE}, {@code GROUP} and {@code SCENARIO} through
     * {@link Suite#around}, {@code WORKER} through {@link Suite#aroundWorker} and {@code STEP} through
     * {@link Suite#aroundEach}. The runtime calls it once per scope for every node, {@code GROUP} and {@code WORKER}
     * on each group bucket and {@code SCENARIO} and {@code STEP} on each scenario.
     *
     * @param scope  scope of the node
     * @param suite  the node
     * @param target what the node runs, and whether a {@code @Where} query or group selects it
     * @return {@code suite} with this provider's wiring, or {@code suite} itself when nothing applies
     */
    Suite wire(Around.Scope scope, Suite suite, ScopeTarget target);

    /**
     * Subscribes this provider's {@link OnEvent} methods to {@code events}, resolving their owners from
     * {@code objects}. Called once per run by whoever owns the run's events.
     *
     * @param events  the run's event source
     * @param objects the run's root object factory
     */
    void subscribe(EventSource events, ObjectFactory objects);
}
