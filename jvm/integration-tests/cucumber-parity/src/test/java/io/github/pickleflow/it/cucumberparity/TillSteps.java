package io.github.pickleflow.it.cucumberparity;

import io.cucumber.datatable.DataTable;
import io.cucumber.docstring.DocString;
import io.cucumber.java.PendingException;
import io.cucumber.java.After;
import io.cucumber.java.AfterStep;
import io.cucumber.java.Before;
import io.cucumber.java.BeforeStep;
import io.cucumber.java.Scenario;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The glue of the parity suite, written for Cucumber, run as it is by Cucumber and by PickleFlow. */
public class TillSteps {

    private int coins;
    private String note = "";
    private int prices;
    private Scenario scenario;

    private boolean opened;
    private int stepsStarted;
    private int stepsEnded;

    // hooks of one order run as Cucumber's reflection finds them: an order of their own fixes it for both runners
    @Before(order = 3)
    public void keep(Scenario scenario) {
        this.scenario = scenario;
    }

    @Before(value = "@hooked", order = 2)
    public void open() {
        opened = true;
    }

    @After(value = "@hooked", order = 2)
    public void close() {
        if (!opened) {
            throw new IllegalStateException("the @After hook ran without the @Before hook");
        }
    }

    @Before(value = "@before-fails", order = 4)
    public void beforeFails() {
        throw new IllegalStateException("the before hook failed");
    }

    @After(value = "@after-fails", order = 3)
    public void afterFails() {
        throw new IllegalStateException("the after hook failed");
    }

    @BeforeStep("@stepped")
    public void beforeStep(Scenario step) {
        assertEquals("Hooks run around each step", step.getName(), "a step hook sees its scenario");
        assertEquals(13, step.getLine());
        stepsStarted++;
    }

    @AfterStep("@stepped")
    public void afterStep() {
        stepsEnded++;
    }

    @Then("{int} steps ran before this one")
    public void stepsRan(int steps) {
        assertEquals(steps + 1, stepsStarted, "the @BeforeStep hooks run");
        assertEquals(steps, stepsEnded, "the @AfterStep hooks run");
    }

    @When("the scenario attaches a text")
    public void attachText() {
        scenario.attach("a text", "text/plain", "note");
    }

    @Given("a till with {int} coins")
    public void till(int coins) {
        this.coins = coins;
    }

    @When("{int} coins are added")
    public void add(int added) {
        coins += added;
    }

    @Then("the till has {int} coins")
    public void has(int expected) {
        assertEquals(expected, coins);
    }

    @Given("um caixa com {int} moedas")
    public void caixa(int moedas) {
        coins = moedas;
    }

    @When("{int} moedas são somadas")
    public void somar(int moedas) {
        coins += moedas;
    }

    @Then("o caixa tem {int} moedas")
    public void tem(int moedas) {
        assertEquals(moedas, coins);
    }

    @Then("the till is closed")
    public void closed() {
        // reached only when the steps before it pass
    }

    @When("the till is audited")
    public void audited() {
        throw new PendingException("the audit is not written yet");
    }

    @When("the till is opened on a sunday")
    public void sunday() {
        assumeTrue(false, "the till does not open on sundays");
    }

    @Given("the note:")
    public void note(DocString note) {
        this.note = note.getContent();
    }

    @Then("the note has {int} lines")
    public void noteLines(int lines) {
        assertEquals(lines, note.split("\n").length);
    }

    @Given("the prices:")
    public void prices(DataTable table) {
        prices = table.asMaps().size();
    }

    @Given("the entries:")
    public void entries(List<String> entries) {
        prices = entries.size();
    }

    @Then("the prices hold {int} items")
    public void priceCount(int count) {
        assertEquals(count, prices);
    }

    @When("the scenario attaches a screenshot")
    public void attach() {
        scenario.attach("not really a png".getBytes(StandardCharsets.UTF_8), "image/png", "screenshot");
    }

    @When("the scenario logs {string}")
    public void log(String text) {
        scenario.log(text);
    }
}
