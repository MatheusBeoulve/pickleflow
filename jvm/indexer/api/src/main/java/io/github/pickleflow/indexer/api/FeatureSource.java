package io.github.pickleflow.indexer.api;

import io.github.pickleflow.gherkin.model.Feature;

import java.net.URI;
import java.util.List;

/**
 * An extension point of the processor: reads the features at locations of a scheme the processor does not read
 * itself, such as {@code jira:PROJ-42} or files of another format, so it can build from them. The processor reads
 * {@code classpath:}, {@code file:} and plain paths itself; it asks the sources for any other URI its
 * {@code pickleflow.features} option lists, the first accepting it reading it.
 *
 * <p>A source is found with {@link java.util.ServiceLoader}, so it is listed in
 * {@code META-INF/services/io.github.pickleflow.indexer.api.FeatureSource} of a jar on the annotation processor path. One
 * URI is one feature file to the processor: its scheme-specific part names the generated specification, as a resource
 * path would ({@code acme:features/shop} gives {@code features.ShopSpecification}) and starts its nodes' ids. The
 * features have no text, so the processor checks their tags on the model and warns of the steps no definition matches,
 * and cannot check, when the specification runs, that they are still what they were.</p>
 *
 * @since 0.1.0
 */
public interface FeatureSource {

    /**
     * @param uri a location of features
     * @return whether this source reads it
     */
    boolean accepts(URI uri);

    /**
     * @param uri a location this source {@linkplain #accepts(URI) accepts}
     * @return the features read there, in order, with the lines and columns of their elements where known
     * @throws RuntimeException when they cannot be read, which fails the compilation with its message
     */
    List<Feature> features(URI uri);
}
