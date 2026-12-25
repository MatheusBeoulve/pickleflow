package io.github.pickleflow.starter.micronauttest.specs;

import jakarta.inject.Singleton;

/** The real price list, which a test's mock replaces. */
@Singleton
public class CataloguePrices implements PriceList {
    @Override
    public int price(String item) {
        return 1;
    }
}
