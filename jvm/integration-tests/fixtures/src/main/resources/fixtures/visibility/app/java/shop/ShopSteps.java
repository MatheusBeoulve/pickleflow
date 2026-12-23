package shop;

import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Then;

public class ShopSteps {

    @Given("the shop opens")
    public void open() {
    }

    @Given("the shop charges {money}")
    public void charge(Money money) {
    }

    @Then("the shop prints a receipt:")
    public void print(Receipt receipt) {
    }
}
