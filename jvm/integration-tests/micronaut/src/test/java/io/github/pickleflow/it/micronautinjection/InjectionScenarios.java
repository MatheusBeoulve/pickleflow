package io.github.pickleflow.it.micronautinjection;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.starter.micronaut.test.MicronautScenarios;
import io.micronaut.context.annotation.Property;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import jakarta.inject.Inject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** The context of the injection scenarios: what describes it is here, what uses it in the other step classes. */
@MicronautScenarios
@Where("@injection")
@MicronautTest
@Property(name = "injection.db", value = "injection")
@Property(name = "injection.greeting", value = "hello")
public class InjectionScenarios {

    @Inject
    PaymentGateway gateway;

    private String note = "";

    @MockBean(RealGateway.class)
    PaymentGateway gateway() {
        return mock(PaymentGateway.class);
    }

    /**
     * @return what the scenario noted on the test instance
     */
    public String note() {
        return note;
    }

    @Given("the @MicronautScenarios class notes {string}")
    public void notes(String note) {
        this.note = note;
    }

    @Then("the @MicronautScenarios class sees the same mock")
    public void seesTheSameMock() {
        assertThat(gateway.pay("tea")).isFalse();
    }
}
