package io.github.pickleflow.starter.standalone.injection;

import io.github.pickleflow.glue.annotation.api.Then;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Provider;
import org.jspecify.annotations.Nullable;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class using Guice's field and method injection. */
public class FieldSteps {

    @Inject
    @Named("casual")
    @Nullable Greeter casual;

    @Inject
    @Named("injection.greeting")
    @Nullable String greeting;

    @Inject
    @Nullable Provider<Ledger> ledgers;

    @Nullable Ledger ledger;

    @Inject
    void setLedger(Ledger ledger) {
        this.ledger = ledger;
    }

    @Then("a step class gets the binding its @Named field names")
    public void namedField() {
        assertThat(casual).isEqualTo(new Greeter("Hi"));
    }

    @Then("a step class gets its constant field")
    public void constantField() {
        assertThat(greeting).isEqualTo("hello");
    }

    @Then("a step class gets its @Inject method called")
    public void injectMethod() {
        assertThat(ledger).isNotNull();
    }

    @Then("a step class gets a Provider of the singleton")
    public void provider() {
        assertThat(ledgers).isNotNull();
        assertThat(ledgers.get()).isSameAs(ledger);
    }
}
