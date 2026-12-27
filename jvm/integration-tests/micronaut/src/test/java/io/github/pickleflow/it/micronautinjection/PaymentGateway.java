package io.github.pickleflow.it.micronautinjection;

/** Takes payments: real in the application, mocked by the scenarios. */
public interface PaymentGateway {

    /**
     * @param item what is paid for
     * @return whether the payment went through
     */
    boolean pay(String item);
}
