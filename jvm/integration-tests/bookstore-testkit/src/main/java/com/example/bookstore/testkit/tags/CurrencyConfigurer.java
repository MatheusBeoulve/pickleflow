package com.example.bookstore.testkit.tags;

import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.Configurer;

/** What {@link Currency} does. */
public final class CurrencyConfigurer implements Configurer {

    private final java.util.Currency currency;

    public CurrencyConfigurer(Currency tag) {
        this.currency = java.util.Currency.getInstance(tag.value());
    }

    @Override
    @SuppressWarnings("resource") // the scope owns its lifetime and closes it
    public void configure(ConfigurationScope scope) {
        // On a feature, this runs once for the feature: its scenarios see what it registers.
        scope.lifetime().addInstance(StoreCurrency.class, new StoreCurrency(currency));
    }
}
