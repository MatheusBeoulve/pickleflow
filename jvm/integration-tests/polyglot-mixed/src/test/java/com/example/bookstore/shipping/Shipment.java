package com.example.bookstore.shipping;

import com.example.bookstore.Money;
import io.github.pickleflow.glue.annotation.api.Then;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the books of one scenario go and how: the Kotlin, Groovy and Java glue share this one instance. It is glue
 * itself, so the container keeps one per scenario.
 */
public class Shipment {

    Region region;
    Carrier carrier;
    Money price;

    @Then("my books go to {region} with {carrier}")
    public void booksGo(Region expectedRegion, Carrier expectedCarrier) {
        assertThat(region).isEqualTo(expectedRegion);
        assertThat(carrier).isEqualTo(expectedCarrier);
    }

    @Then("shipping costs {price}")
    public void shippingCosts(Money expected) {
        assertThat(price).isEqualTo(expected);
    }
}
