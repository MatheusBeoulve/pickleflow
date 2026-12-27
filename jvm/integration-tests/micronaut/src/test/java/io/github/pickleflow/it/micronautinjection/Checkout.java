package io.github.pickleflow.it.micronautinjection;

import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

/** Checks out through the payment gateway. */
@Singleton
@Requires(property = "injection.db")
public class Checkout {

    private final PaymentGateway gateway;

    public Checkout(PaymentGateway gateway) {
        this.gateway = gateway;
    }

    /**
     * @param item what is bought
     * @return whether it was paid
     */
    public boolean buy(String item) {
        return gateway.pay(item);
    }
}
