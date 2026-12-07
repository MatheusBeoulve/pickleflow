package io.pickleflow.processor;

import io.pickleflow.gherkin.DefaultGherkin;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.processor.api.FeatureSource;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads {@code test:} locations from texts a test puts here first, as a source of feature models would: the processor
 * sees only the parsed features. {@code test:broken} fails.
 */
public final class TestFeatureSource implements FeatureSource {

    private static final Map<String, String> TEXTS = new ConcurrentHashMap<>();
    private static final Map<String, List<Feature>> FEATURES = new ConcurrentHashMap<>();

    /** Lets {@code test:<name>} read {@code text}. */
    static void put(String name, String text) {
        FEATURES.remove(name);
        TEXTS.put(name, text);
    }

    /** Lets {@code test:<name>} return pre-built {@code features}. */
    static void putFeatures(String name, List<Feature> features) {
        TEXTS.remove(name);
        FEATURES.put(name, List.copyOf(features));
    }

    @Override
    public boolean accepts(URI uri) {
        return "test".equals(uri.getScheme());
    }

    @Override
    public List<Feature> features(URI uri) {
        String name = uri.getSchemeSpecificPart();
        if (name.equals("broken")) {
            throw new IllegalStateException("the source is down");
        }
        List<Feature> preset = FEATURES.get(name);
        if (preset != null) {
            return preset;
        }
        String text = TEXTS.get(name);
        if (text == null) {
            throw new IllegalArgumentException("no text " + name);
        }
        return DefaultGherkin.standard().parse(text, uri);
    }
}
