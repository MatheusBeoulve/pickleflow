package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

/** A bean glue uses: it reads the price list and a property the test sets. */
@Singleton
public class Till {
    private final PriceList prices;
    private final String greeting;

    public Till(PriceList prices, @Value("${shop.greeting:none}") String greeting) {
        this.prices = prices;
        this.greeting = greeting;
    }

    public int ring(String item) {
        return prices.price(item);
    }

    public String greeting() {
        return greeting;
    }
}
