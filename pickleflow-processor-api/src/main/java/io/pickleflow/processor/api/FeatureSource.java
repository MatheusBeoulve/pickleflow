package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.Feature;

import java.net.URI;
import java.util.List;

/**
 * An extension point of the processor: reads the features at the locations it accepts, such as
 * {@code classpath:} resources or files of another format, so the processor can build from them.
 */
public interface FeatureSource {

    /**
     * @param uri a location of features
     * @return whether this source reads it
     */
    boolean accepts(URI uri);

    /**
     * @param uri a location this source {@linkplain #accepts(URI) accepts}
     * @return the features read there, in order
     */
    List<Feature> features(URI uri);
}
