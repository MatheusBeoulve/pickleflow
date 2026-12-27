package io.github.pickleflow.it.springinjection;

/** Checks out through the payment gateway. */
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
