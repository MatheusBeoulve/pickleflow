package io.pickleflow.processor.api;

import java.net.URI;

/**
 * One {@code .feature} file, compiled: the processor generates one per feature, every step already bound to its glue,
 * and lists it in {@code META-INF/services}. Runtimes find compiled features through {@code ServiceLoader} and build
 * each one's tree with their own {@link FeatureBuilder}.
 */
public interface CompiledFeature {

    /**
     * @return where the feature was read from (a {@code classpath:} URI for the default feature source)
     */
    URI source();

    /**
     * Describes the feature to {@code builder}: the glue it needs, then its groups, rules, outlines, scenarios, steps,
     * and the hooks the processor matched to each.
     *
     * @param builder the runtime's builder
     */
    void build(FeatureBuilder builder);
}
