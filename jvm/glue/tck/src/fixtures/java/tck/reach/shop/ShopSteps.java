package tck.reach.shop;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;
import tck.reach.money.MoneyTypes.Money;

/** Project glue needing package converters of another package: refused, yet read for what it is. */
public class ShopSteps {

    @Given("a price of {money}")
    public void price(Money money) {}

    @Then("the receipt is:")
    public void receipt(Money receipt) {}

    @Then("the shop is open")
    public void open() {}
}
