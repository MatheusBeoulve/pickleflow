package io.github.pickleflow.it.springinjection;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.starter.springboot.test.SpringScenarios;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

/** The context of the injection scenarios: what describes it is here, what uses it in the other step classes. */
@SpringScenarios
@Where("@injection")
@SpringBootTest(classes = InjectionApp.class, properties = "injection.greeting=hello")
@RecordApplicationEvents
@Transactional
public class InjectionScenarios {

    @MockitoBean
    PaymentGateway gateway;

    private String note = "";

    /**
     * @return what the scenario noted on the test instance
     */
    public String note() {
        return note;
    }

    @Given("the @SpringScenarios class notes {string}")
    public void notes(String note) {
        this.note = note;
    }

    @Then("the @SpringScenarios class sees the same mock")
    public void seesTheSameMock() {
        assertThat(gateway.pay("tea")).isFalse();
    }
}
