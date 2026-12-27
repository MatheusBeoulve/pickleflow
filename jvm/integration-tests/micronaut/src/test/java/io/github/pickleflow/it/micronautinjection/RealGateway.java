package io.github.pickleflow.it.micronautinjection;

import io.micronaut.context.annotation.Requires;
import jakarta.inject.Singleton;

/** The application's payment gateway, which takes every payment. */
@Singleton
@Requires(property = "injection.db")
public class RealGateway implements PaymentGateway {

    @Override
    public boolean pay(String item) {
        return true;
    }
}
