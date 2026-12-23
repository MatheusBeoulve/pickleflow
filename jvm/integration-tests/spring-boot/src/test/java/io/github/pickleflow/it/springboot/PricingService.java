package io.github.pickleflow.it.springboot;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service("pricingService")
public class PricingService {

    private final int taxRatePercent;

    public PricingService(@Value("${shop.tax-rate:0}") int taxRatePercent) {
        this.taxRatePercent = taxRatePercent;
    }

    public int totalWithTax(int subtotal) {
        return subtotal + (subtotal * taxRatePercent / 100);
    }
}
