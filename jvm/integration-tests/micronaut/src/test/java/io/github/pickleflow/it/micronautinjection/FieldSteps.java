package io.github.pickleflow.it.micronautinjection;

import io.github.pickleflow.glue.annotation.api.Then;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.BeanProvider;
import io.micronaut.context.annotation.Value;
import io.micronaut.context.env.Environment;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.inject.Provider;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class using Micronaut's field, setter and lifecycle injection. */
public class FieldSteps {

    @Inject
    Checkout checkout;

    @Value("${injection.greeting}")
    String greeting;

    @Inject
    @Named("casual")
    Greeter casual;

    @Inject
    Provider<Checkout> checkoutProvider;

    @Inject
    BeanProvider<Checkout> checkoutBeanProvider;

    @Inject
    Optional<Runnable> absent;

    @Inject
    List<Greeter> greeters;

    @Inject
    Environment environment;

    @Inject
    ApplicationContext context;

    Orders orders;

    boolean constructed;

    @Inject
    void setOrders(Orders orders) {
        this.orders = orders;
    }

    @PostConstruct
    void construct() {
        constructed = true;
    }

    @Then("a step class gets its @Inject field")
    public void injectField() {
        assertThat(checkout).isNotNull();
    }

    @Then("a step class gets its @Inject setter called")
    public void injectSetter() {
        assertThat(orders).isNotNull();
    }

    @Then("a step class gets its @Value field")
    public void valueField() {
        assertThat(greeting).isEqualTo("hello");
    }

    @Then("a step class gets the bean its @Named field names")
    public void named() {
        assertThat(casual.greeting()).isEqualTo("Hi");
    }

    @Then("a step class gets a Provider, a BeanProvider, an Optional and a List of beans")
    public void providers() {
        assertThat(checkoutProvider.get()).isSameAs(checkout);
        assertThat(checkoutBeanProvider.get()).isSameAs(checkout);
        assertThat(absent).isEmpty();
        assertThat(greeters).extracting(Greeter::greeting).containsExactlyInAnyOrder("Good day", "Hi");
    }

    @Then("a step class gets the Environment and the ApplicationContext")
    public void environmentAndContext() {
        assertThat(environment.getProperty("injection.greeting", String.class)).contains("hello");
        assertThat(context.getBean(Checkout.class)).isSameAs(checkout);
    }

    @Then("a step class has its @PostConstruct method called")
    public void postConstruct() {
        assertThat(constructed).isTrue();
    }
}
