package io.github.pickleflow.starter.cdi.injection;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Named;

/** Produces the formal and the casual greeter. */
@ApplicationScoped
public class Greeters {

    @Produces
    @Named("formal")
    Greeter formal() {
        return new Greeter("Good day");
    }

    @Produces
    @Named("casual")
    Greeter casual() {
        return new Greeter("Hi");
    }
}
