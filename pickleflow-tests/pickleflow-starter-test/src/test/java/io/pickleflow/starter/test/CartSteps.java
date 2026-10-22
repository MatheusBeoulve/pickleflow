package io.pickleflow.starter.test;

import io.pickleflow.lang.en.Given;
import io.pickleflow.lang.en.Then;
import io.pickleflow.lang.en.When;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.processor.api.Glue;
import io.pickleflow.processor.api.Middleware;
import io.pickleflow.processor.api.Where;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Glue
public class CartSteps {

    private int currentTotalCents;

    @Middleware(scope = Middleware.Scope.SCENARIO, order = 0)
    @Where("@Retry")
    void verifyRetryTag(Retry retry, Context ctx, Invocation next) throws Throwable {
        assertThat(retry.maxAttempts()).isGreaterThanOrEqualTo(2);
        next.proceed(ctx);
    }

    @Given("the storefront catalog is initialized")
    void initCatalog() {
        currentTotalCents = 0;
    }

    @When("a cart worth {cents} named {string}")
    void cartWorth(int cents, String tier) {
        assertThat(tier).isNotBlank();
        currentTotalCents = cents;
    }

    @Then("the cart total in cents is {int}")
    void verifyTotal(int expectedCents) {
        assertThat(currentTotalCents).isEqualTo(expectedCents);
    }

    @When("the order items are submitted:")
    void submitItems(Map<String, String> items) {
        assertThat(items).containsEntry("BK-01", "2");
    }

    @Then("the confirmation payload is:")
    void verifyPayload(String json) {
        assertThat(json).isEqualTo("{\"status\":\"CONFIRMED\"}");
    }
}
