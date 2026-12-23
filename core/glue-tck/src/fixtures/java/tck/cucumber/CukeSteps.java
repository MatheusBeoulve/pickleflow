package tck.cucumber;

import io.cucumber.datatable.DataTable;
import io.cucumber.docstring.DocString;
import io.cucumber.java.After;
import io.cucumber.java.AfterAll;
import io.cucumber.java.Before;
import io.cucumber.java.BeforeAll;
import io.cucumber.java.DataTableType;
import io.cucumber.java.DefaultParameterTransformer;
import io.cucumber.java.DocStringType;
import io.cucumber.java.ParameterType;
import io.cucumber.java.Scenario;
import io.cucumber.java.Transpose;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.cucumber.java.pt.Dado;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

/** Cucumber glue, read through the Cucumber dialect. */
public class CukeSteps {

    /** Money, in cents. */
    public record Money(int cents) {}

    /** An item of a table. */
    public record Item(String sku) {}

    /** A note given as a DocString. */
    public record Note(String text) {}

    @BeforeAll
    public static void beforeAll() {}

    @AfterAll(order = 5)
    public static void afterAll() {}

    @Before("@cuke")
    public void before(Scenario scenario) {}

    @After(value = "@cuke", order = 20)
    public void after(Scenario scenario) {}

    @Before
    public void plainBefore() {}

    @ParameterType("([0-9]+)c")
    public Money money(String digits) {
        return new Money(Integer.parseInt(digits));
    }

    @DataTableType
    public Item item(Map<String, String> row) {
        return new Item(row.get("sku"));
    }

    @DocStringType(contentType = "note")
    public Note note(String text) {
        return new Note(text);
    }

    @DefaultParameterTransformer
    public Object transform(String value, Type type) {
        return value;
    }

    @Given("a Cucumber wallet with {money}")
    public void wallet(Money money) {}

    @When("items are scanned:")
    public void scan(@Transpose DataTable table) {}

    @When("rows are listed:")
    public void rows(List<Map<String, String>> rows) {}

    @When("the items are:")
    public void items(List<Item> items) {}

    @When("the note reads:")
    public void readNote(DocString note) {}

    @Then("^Cucumber completes in (\\d+) steps$")
    public void done(int steps) {}

    @Dado("uma carteira")
    public void carteira() {}
}
