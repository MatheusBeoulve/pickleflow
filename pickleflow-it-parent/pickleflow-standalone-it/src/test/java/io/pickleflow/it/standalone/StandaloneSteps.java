package io.pickleflow.it.standalone;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.glue.annotation.api.When;
import org.assertj.core.api.Assertions;

import java.util.concurrent.atomic.AtomicInteger;

public class StandaloneSteps {

    private static final AtomicInteger ATTEMPTS = new AtomicInteger();

    private final SessionState session;
    private final Configuration configuration;

    public StandaloneSteps(SessionState session, Configuration configuration) {
        this.session = session;
        this.configuration = configuration;
    }

    @Given("the environment is {string}")
    public void environmentIs(String env) {
        session.setEnvironment(env);
        Assertions.assertThat(env).isEqualTo("standalone");
    }

    @Given("the scenario name is {string}")
    public void scenarioNameIs(String name) {
        session.setScenarioName(name);
        Assertions.assertThat(name).isEqualTo("Apply configured discount and recover on retry");
    }

    @When("a flaky gateway succeeds on attempt {int}")
    public void flakyGateway(int succeedOn) {
        int current = ATTEMPTS.incrementAndGet();
        if (current < succeedOn) {
            throw new AssertionError("Transient gateway error on attempt " + current);
        }
    }

    @Then("the configured discount is {int} percent")
    public void discountIs(int expectedDiscount) {
        Assertions.assertThat(session.environment()).isEqualTo("standalone");
        Assertions.assertThat(configuration.get("shop.discount", Integer.class)).contains(expectedDiscount);
        Assertions.assertThat(SessionState.CLOSED_COUNT.get()).isGreaterThanOrEqualTo(1);
    }
}
