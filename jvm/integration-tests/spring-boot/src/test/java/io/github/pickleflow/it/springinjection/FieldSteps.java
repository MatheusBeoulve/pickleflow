package io.github.pickleflow.it.springinjection;

import io.github.pickleflow.glue.annotation.api.Then;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** A step class using Spring's field, setter and lifecycle injection. */
public class FieldSteps {

    @Autowired
    Checkout checkout;

    @Value("${injection.greeting}")
    String greeting;

    @Autowired
    @Qualifier("casual")
    Greeter casual;

    @Autowired
    ObjectProvider<Checkout> checkoutProvider;

    @Autowired
    Optional<AuditTrail> audit;

    @Autowired
    List<Greeter> greeters;

    @Resource(name = "formalGreeter")
    Greeter formal;

    @Autowired
    Environment environment;

    @Autowired
    ApplicationContext context;

    Orders orders;

    boolean constructed;

    @Autowired
    void setOrders(Orders orders) {
        this.orders = orders;
    }

    @PostConstruct
    void construct() {
        constructed = true;
    }

    @Then("a step class gets its @Autowired field")
    public void autowiredField() {
        assertThat(checkout).isNotNull();
    }

    @Then("a step class gets its @Autowired setter called")
    public void autowiredSetter() {
        assertThat(orders).isNotNull();
    }

    @Then("a step class gets its @Value field")
    public void valueField() {
        assertThat(greeting).isEqualTo("hello");
    }

    @Then("a step class gets the bean its @Qualifier names")
    public void qualifier() {
        assertThat(casual.greeting()).isEqualTo("Hi");
    }

    @Then("a step class gets an ObjectProvider, an Optional and a List of beans")
    public void providers() {
        assertThat(checkoutProvider.getObject()).isSameAs(checkout);
        assertThat(audit).isEmpty();
        assertThat(greeters).extracting(Greeter::greeting).containsExactlyInAnyOrder("Good day", "Hi");
    }

    @Then("a step class gets the bean its @Resource names")
    public void resource() {
        assertThat(formal.greeting()).isEqualTo("Good day");
    }

    @Then("a step class gets the Environment and the ApplicationContext")
    public void environmentAndContext() {
        assertThat(environment.getProperty("injection.greeting")).isEqualTo("hello");
        assertThat(context.getBean(Checkout.class)).isSameAs(checkout);
    }

    @Then("a step class has its @PostConstruct method called")
    public void postConstruct() {
        assertThat(constructed).isTrue();
    }
}
