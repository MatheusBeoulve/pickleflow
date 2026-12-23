package io.github.pickleflow.it.micronaut;

import io.github.pickleflow.config.api.Configuration;
import jakarta.inject.Singleton;

/**
 * Verifies that PickleFlow's {@link Configuration} is injectable into compile-time Micronaut beans.
 */
@Singleton
public class StoreConfigHolder {

    private final Configuration configuration;

    public StoreConfigHolder(Configuration configuration) {
        this.configuration = configuration;
    }

    public String currency() {
        return configuration.get("shop.currency", String.class).orElse("");
    }
}
