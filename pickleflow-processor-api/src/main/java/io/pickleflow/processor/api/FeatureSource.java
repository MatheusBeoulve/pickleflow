package io.pickleflow.processor.api;

import io.pickleflow.gherkin.model.Feature;

import java.net.URI;
import java.util.List;

public interface FeatureSource {

    boolean accepts(URI uri);

    List<Feature> features(URI uri);
}
