package io.github.pickleflow.it.micronaut;

import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;

@Singleton
public class PricingService {

    private final int taxRatePercent;

    public PricingService(@Value("${shop.tax-rate:0}") int taxRatePercent) {
        this.taxRatePercent = taxRatePercent;
    }

    public int totalWithTax(int subtotal) {
        return subtotal + (subtotal * taxRatePercent / 100);
    }
}
