package io.github.pickleflow.indexer.api;

import io.github.pickleflow.gherkin.model.Feature;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class IndexerApiTest {

    @Test
    void featureSourceReadsTheUrisItAccepts() {
        Map<String, String> resources = Map.of(
                "classpath:features/checkout.feature", "Feature: Checkout",
                "classpath:features/billing/pricing.feature", "Feature: Pricing");
        FeatureSource firstLines = new FeatureSource() {
            @Override
            public boolean accepts(URI uri) {
                return "classpath".equals(uri.getScheme()) && uri.toString().endsWith(".feature");
            }

            @Override
            public List<Feature> features(URI uri) {
                return List.of(Feature.builder()
                        .name(resources.get(uri.toString()).substring("Feature: ".length()))
                        .sourceUri(uri)
                        .build());
            }
        };

        assertThat(firstLines.accepts(URI.create("file:/tmp/notes.txt"))).isFalse();
        assertThat(resources.keySet().stream().sorted().map(URI::create).filter(firstLines::accepts)
                .flatMap(uri -> firstLines.features(uri).stream()))
                .extracting(Feature::name, f -> String.valueOf(f.sourceUri()))
                .containsExactly(
                        Tuple.tuple("Pricing", "classpath:features/billing/pricing.feature"),
                        Tuple.tuple("Checkout", "classpath:features/checkout.feature"));
    }
}
