package io.github.pickleflow.platform.api;

import java.util.List;

/**
 * The features of one compilation and the glue they bind to, as the processor generates it: one implementation per
 * compilation holding features, listed for {@link java.util.ServiceLoader}. The runtime reads the features where
 * {@link #features()} says when a run starts, as they are then, binds their steps, hooks and tags to the glue, and
 * puts the features it keeps under the run's {@link Descriptor.Kind#RUN RUN} node.
 *
 * <p>Glue reaches the features of every package, or, when it names a {@code featurePackage}, those of that package
 * only: the package a feature file's directory names, each directory made a Java identifier, such as
 * {@code features.shop} for {@code features/shop/cart.feature}.</p>
 *
 * @since 0.1.0
 */
public interface ExecutableSpecification {

    /**
     * @return where the compilation's features are
     */
    List<FeatureLocation> features();

    /**
     * @return the step definitions the features' steps may run
     */
    List<StepDefinition> steps();

    /**
     * @return the parameter types the step definitions' patterns name, besides the built-in ones they replace
     */
    List<ParameterTypeDefinition> parameterTypes();

    /**
     * @return the arounds wrapping the lifetimes of the run, the features, rules and scenarios
     */
    List<AroundDefinition> arounds();

    /**
     * @return the observers of the run's events
     */
    List<ObserverDefinition> observers();

    /**
     * @return the {@code @Meta} tag types known to the compilation, with any constraints or policies they declare
     */
    List<TagDefinition> tags();

    /**
     * @return configurers selected by query filters on the compilation's glue, outside any tag definition
     */
    default List<ConfigurerDefinition> configurers() {
        return List.of();
    }
}
