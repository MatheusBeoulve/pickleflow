package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;

import java.util.Map;

/** A test class giving its properties, as one starting a container would. */
@MicronautTest(environments = "provided")
public class ProvidedTest implements TestPropertyProvider {
    @Override
    public Map<String, String> getProperties() {
        return Map.of("shop.greeting", "provided");
    }
}
