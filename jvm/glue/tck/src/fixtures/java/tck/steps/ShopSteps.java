package tck.steps;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Observer;
import io.github.pickleflow.glue.annotation.api.ParameterType;
import io.github.pickleflow.glue.annotation.api.Step;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.Transpose;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Execution;

import java.util.List;

/** Steps, converters, an around and an observer, all read as written. */
public class ShopSteps {

    /** A line of an order. */
    public record Line(String sku, int quantity) {}

    /** A document a step is given. */
    public record Payload(String body) {}

    @ParameterType(value = "{sku}", regexps = "SKU-\\d+", description = "A catalog SKU")
    public String sku(String raw) {
        return raw;
    }

    @DataTableType
    public List<Line> lines(DataTable table) {
        return List.of();
    }

    @DocStringType("json")
    public Payload json(String body) {
        return new Payload(body);
    }

    @Given(value = "a stocked item {sku}", description = "Stocks an item")
    public void stock(String sku) {}

    @When("{int} items are added")
    public void add(int count) {}

    @When("the order lines are:")
    public void order(@Transpose List<Line> lines) {}

    @When("the basket is:")
    public void basket(DataTable table) {}

    @Then("the payload is:")
    public void payload(Payload payload) {}

    @Then(value = "^the total is (\\d+)\\.(\\d{2})$", patternKind = StepType.PatternKind.REGEX)
    public void total(int units, int cents) {}

    @Step("audit {string}")
    @Step("log {string}")
    public void audit(String message) {}

    @Deprecated
    @Given("an old step")
    public void old() {}

    @Around(scope = "scenario", order = 2)
    @Where("@shop")
    public void aroundScenario(Execution execution) {}

    @Around(scope = "step")
    @Where("@shop")
    public void aroundStep(Execution execution) {}

    @Observer(order = 1)
    public void seen(Event event) {}
}
