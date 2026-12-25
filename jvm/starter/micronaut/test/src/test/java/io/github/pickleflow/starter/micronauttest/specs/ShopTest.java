package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Property;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;

/** A test class with a property and a mock: scopes run as its tests see both. */
@MicronautTest
@Property(name = "shop.greeting", value = "from-test")
public class ShopTest {

    @Inject
    PriceList prices;

    @MockBean(CataloguePrices.class)
    PriceList prices() {
        return item -> 7;
    }

    public PriceList injectedPrices() {
        return prices;
    }
}
