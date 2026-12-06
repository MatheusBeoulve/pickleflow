package io.pickleflow.platform.api;

import java.util.List;

/**
 * The execution tree of one feature file, as the processor generates it: one implementation per file, listed for
 * {@link java.util.ServiceLoader}. The runtime finds them, selects what to run, and puts the features it keeps under
 * the run's {@link Descriptor.Kind#RUN RUN} node, so selection and run-wide parallelism stay runtime choices.
 *
 * @since 0.1.0
 */
public interface ExecutableSpecification {

    /**
     * @return the file's features, in declaration order, each a {@link Descriptor.Kind#FEATURE FEATURE}
     *         {@link Container}
     * @throws IllegalStateException if the features cannot be what the feature file says now: a specification
     *                               generated from a file's text throws it when the file it can read has changed since,
     *                               rather than running the features as they were
     */
    List<Container> features();

    /**
     * @return the glue classes the features' steps and hooks are bound to, for the run to add to its
     *         {@link io.pickleflow.injection.api.ObjectContainer}
     */
    List<Class<?>> glue();
}
