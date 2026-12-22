package com.example.bookstore.shipping;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** One index and one specification cover the Java, Kotlin and Groovy glue together. */
class BuildOutputTest {

    private static final Path GENERATED = Path.of("build/generated/pickleflow/test/com/example/bookstore/shipping");

    @Test
    void indexesTheGlueOfAllThreeLanguages() {
        assertThat(GENERATED.resolve("Shipment__PickleFlow.class")).isRegularFile();
        assertThat(GENERATED.resolve("ShippingSteps__PickleFlow.class")).isRegularFile();
        assertThat(GENERATED.resolve("ShippingTypes__PickleFlow.class")).isRegularFile();
        assertThat(GENERATED.resolve("CarrierSteps__PickleFlow.class")).isRegularFile();
        assertThat(Files.exists(Path.of("build/generated/source/kapt"))).isFalse();
    }
}
