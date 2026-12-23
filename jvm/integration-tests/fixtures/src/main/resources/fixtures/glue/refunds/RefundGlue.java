package refunds;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.ParameterType;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

public class RefundGlue {

    public record Money(String formatted) {}

    public record LedgerEntry(String kind, String detail) {}

    public record Confirmation(String body) {}

    private String lastMoney = "";
    private String lastEntry = "";

    @ParameterType(value = "{money}", regexps = "EUR-\\d+")
    public Money money(String raw) {
        return new Money("REFUND:" + raw);
    }

    @DataTableType
    public LedgerEntry ledger(DataTable table) {
        return new LedgerEntry("REFUND-TABLE", table.cell(0, 0));
    }

    @DocStringType("json")
    public Confirmation confirmation(String raw) {
        return new Confirmation("REFUND-DOC:" + raw.strip());
    }

    @Given("a payment of {money}")
    public void payment(Money money) {
        this.lastMoney = money.formatted();
    }

    @When("a payment ledger entry:")
    public void entry(LedgerEntry entry) {
        this.lastEntry = entry.kind() + "=" + entry.detail();
    }

    @Then("a payment confirmation:")
    public void confirm(Confirmation confirmation) {
        if (!lastMoney.startsWith("REFUND:") || !lastEntry.startsWith("REFUND-TABLE=")
                || !confirmation.body().startsWith("REFUND-DOC:")) {
            throw new AssertionError("Unexpected refund state: " + lastMoney + " / " + lastEntry);
        }
    }
}
