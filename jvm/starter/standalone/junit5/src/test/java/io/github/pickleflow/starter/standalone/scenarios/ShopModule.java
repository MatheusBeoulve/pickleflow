package io.github.pickleflow.starter.standalone.scenarios;

import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import io.github.pickleflow.config.api.Configuration;

/** The shop's bindings: a stock holding the items the run's configuration names. */
public final class ShopModule extends AbstractModule {

    @Provides
    @Singleton
    Stock stock(Configuration configuration) {
        String stocked = configuration.get("shop.stocked", String.class).orElse("");
        return item -> stocked.equals(item) ? 1 : 0;
    }
}
