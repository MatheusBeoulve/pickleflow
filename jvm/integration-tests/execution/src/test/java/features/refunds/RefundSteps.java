package features.refunds;

import com.acme.shop.support.RunRecorder;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.ParameterType;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;

public class RefundSteps {

    public record Money(String value) {}

    public record Entry(String detail) {}

    public record Confirmation(String status) {}

    private final RunRecorder recorder;
    private String money = "";
    private String entry = "";

    public RefundSteps(RunRecorder recorder) {
        this.recorder = recorder;
    }

    @ParameterType(value = "{money}", regexps = "EUR-\\d+")
    public Money money(String raw) {
        return new Money("REFUND:" + raw);
    }

    @DataTableType
    public Entry entry(DataTable table) {
        return new Entry(table.cell(0, 0));
    }

    @DocStringType("json")
    public Confirmation confirmation(String raw) {
        return new Confirmation("REFUND:" + raw.strip());
    }

    @Given("a package transaction of {money}")
    public void transaction(Money money) {
        this.money = money.value();
    }

    @When("recording package ledger:")
    public void ledger(Entry entry) {
        this.entry = entry.detail();
    }

    @Then("the package settlement completes:")
    public void settlement(Confirmation confirmation) {
        recorder.record("pkg:" + money + ":" + entry + ":" + confirmation.status());
    }
}
