package demo;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.DataTableType;
import io.pickleflow.glue.annotation.api.DocStringType;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.ParameterType;
import io.pickleflow.glue.annotation.api.Step;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.glue.annotation.api.When;

import java.util.List;

public class ShopGlue {

    public record Item(String sku) {}

    public record OrderPayload(String body) {}

    @ParameterType(value = "{sku}", regexps = "SKU-\\d+", description = "Catalog SKU")
    public String sku(String raw) {
        return raw;
    }

    @DataTableType
    public List<Item> items(DataTable table) {
        return List.of();
    }

    @DocStringType("json")
    public OrderPayload json(String raw) {
        return new OrderPayload(raw);
    }

    @Given(value = "a stocked item {sku}", description = "Stocks an item")
    public void stock(String sku) {}

    @Given("the following catalog items:")
    public void catalog(List<Item> items) {}

    @Given(value = "a legacy stocked item {sku}", deprecated = "Use 'a stocked item {sku}' instead")
    public void legacyStock(String sku) {}

    @Deprecated
    @Given("an old java step")
    public void oldJavaStep() {}

    @Given("the environment is {string}")
    public void env(String env) {}

    @Given("a customer note {string}")
    public void note(String note) {}

    @Arrange("a configured tenant {word}")
    public void tenant(String tenant) {}

    @Step("audit log records {string}")
    public void auditAny(String msg) {}

    @Step("price is {float} for {word}")
    @Step("cost is {float} for {word}")
    public void price(double amount, String currency) {}

    @When("the total count is {int}")
    public void count(int n) {}

    @Then(value = "^balance equals (\\d+)\\.(\\d{2})$", patternKind = StepType.PatternKind.REGEX)
    public void balance(int units, int cents) {}

    @When("the customer buys {sku}")
    public void buy(String sku) {}

    @When("the order payload is:")
    public void payload(OrderPayload payload) {}

    @When("the customer cancels order {int}")
    public void cancelByExpr(int orderId) {}

    @When(value = "^the customer cancels order (\\d+)$", patternKind = StepType.PatternKind.REGEX)
    public void cancelByRegex(int orderId) {}

    @Then("the order is confirmed")
    public void confirmed() {}

    @Then("the receipt includes {sku}")
    public void receipt(String sku) {}
}
