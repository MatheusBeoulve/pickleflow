package io.pickleflow.editor.lsp.jvm.fixtures;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.DataTableType;
import io.pickleflow.glue.annotation.api.DocStringType;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.ParameterType;
import io.pickleflow.glue.annotation.api.Step;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.glue.annotation.api.When;

/** Sample PickleFlow glue class fixture scanned from bytecode without loading the class. */
public class SampleGlue {

    public record OrderPayload(String sku) {}

    public record CustomerRows(int count) {}

    @ParameterType(value = "{cents}", regexps = "\\d+", description = "Amount in cents")
    public long cents(String raw) {
        return Long.parseLong(raw);
    }

    @DataTableType
    public CustomerRows customerRows(DataTable table) {
        return new CustomerRows(table.rows().size());
    }

    @DocStringType({"json", "application/json"})
    public OrderPayload orderPayload(String body) {
        return new OrderPayload(body);
    }

    @Given(value = "a cart worth {cents}", description = "Initializes cart total")
    public void cartWorth(long totalCents) {
    }

    @ArrangeStep("a customer with items:")
    public void customerWithItems(DataTable items) {
    }

    @Given("these registered customers:")
    public void registeredCustomers(CustomerRows rows) {
    }

    @When("the order is submitted:")
    public void submitOrder(OrderPayload payload) {
    }

    @Step("the receipt is ready")
    @Step(value = "^the receipt shows (\\d+) cents$", patternKind = StepType.PatternKind.REGEX)
    public void receiptReady() {
    }

    @Then("everything is settled")
    @Deprecated
    public void settled() {
    }
}
