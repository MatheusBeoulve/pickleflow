package io.pickleflow.processor.api;

/**
 * Service provider interface supplying compile-time registered {@link GlueDefinition}s for runtime assembly by
 * {@code pickleflow-platform}.
 */
@FunctionalInterface
public interface GlueProvider {

    /**
     * @return immutable glue, step, middleware, converter, and event definitions contributed by this provider
     */
    GlueDefinition definition();
}
