package io.github.pickleflow.it.springboot;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.starter.springboot.test.SpringScenarios;
import org.assertj.core.api.Assertions;
import org.springframework.boot.test.context.SpringBootTest;

/** The shop's scenarios, run as Spring Boot tests of the shop application. */
@SpringScenarios
@SpringBootTest(classes = DemoShopApplication.class)
public class ShopSteps {

    private final PricingService pricingService;
    private final CartState cartState;
    private final Configuration configuration;

    public ShopSteps(PricingService pricingService, CartState cartState, Configuration configuration) {
        this.pricingService = pricingService;
        this.cartState = cartState;
        this.configuration = configuration;
    }

    @Given("the store currency is {string}")
    public void storeCurrency(String currency) {
        Assertions.assertThat(currency).isEqualTo("USD");
        Assertions.assertThat(configuration.get("shop.currency", String.class)).contains("USD");
        Assertions.assertThat(cartState.lastTotal()).isZero();
    }

    @When("the customer checks out an item priced at {int}")
    public void checkoutItem(int subtotal) {
        cartState.setLastTotal(pricingService.totalWithTax(subtotal));
    }

    @Then("the taxed total is {string}")
    public void taxedTotalIs(String expectedTotal) {
        Assertions.assertThat(Integer.toString(cartState.lastTotal())).isEqualTo(expectedTotal);
    }

    @Then("the scenario cart state stays isolated")
    public void cartStateIsolated() {
        boolean firstTime = CartState.SEEN_INSTANCES.add(cartState.instanceNumber());
        Assertions.assertThat(firstTime)
                .as("Expected a fresh @ScenarioScoped CartState per scenario, saw duplicate #%d",
                        cartState.instanceNumber())
                .isTrue();
    }
}
