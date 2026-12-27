package io.github.pickleflow.starter.cdi.injection;

import io.github.pickleflow.glue.annotation.api.Then;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.jspecify.annotations.Nullable;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class using CDI's field, initializer and lifecycle injection. */
public class FieldSteps {

    @Inject
    @Nullable Ledger ledger;

    @Inject
    @Named("casual")
    @Nullable Greeter casual;

    @Inject
    @Nullable Instance<Ledger> ledgers;

    @Nullable Greeter formal;

    boolean constructed;

    @Inject
    void setFormal(@Named("formal") Greeter formal) {
        this.formal = formal;
    }

    @PostConstruct
    void construct() {
        constructed = true;
    }

    @Then("a step class gets its @Inject field")
    public void injectField() {
        assertThat(ledger).isNotNull();
    }

    @Then("a step class gets the bean its @Named field names")
    public void namedField() {
        assertThat(casual).isEqualTo(new Greeter("Hi"));
    }

    @Then("a step class gets its @Inject initializer method called")
    public void initializer() {
        assertThat(formal).isEqualTo(new Greeter("Good day"));
    }

    @Then("a step class gets an Instance of a bean")
    public void instance() {
        assertThat(ledgers).isNotNull();
        assertThat(ledgers.get().entries).isSameAs(ledger.entries);
    }

    @Then("a step class has its @PostConstruct method called")
    public void postConstruct() {
        assertThat(constructed).isTrue();
    }
}
