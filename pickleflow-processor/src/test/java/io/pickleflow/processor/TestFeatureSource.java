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

    /** Lets {@code test:<name>} read {@code text}. */
    static void put(String name, String text) {
        TEXTS.put(name, text);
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
        String text = TEXTS.get(name);
        if (text == null) {
            throw new IllegalArgumentException("no text " + name);
        }
        return DefaultGherkin.standard().parse(text, uri);
    }
}
