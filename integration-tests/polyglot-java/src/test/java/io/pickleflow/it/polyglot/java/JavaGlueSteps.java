package io.pickleflow.it.polyglot.java;

import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.glue.annotation.api.Around;
import io.pickleflow.glue.annotation.api.DataTableType;
import io.pickleflow.glue.annotation.api.DefaultConverter;
import io.pickleflow.glue.annotation.api.DocStringType;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Observer;
import io.pickleflow.glue.annotation.api.ParameterType;
import io.pickleflow.glue.annotation.api.Step;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.glue.annotation.api.Transpose;
import io.pickleflow.glue.annotation.api.When;
import io.pickleflow.glue.annotation.api.Where;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Execution;
import org.assertj.core.api.Assertions;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class JavaGlueSteps {

    static final AtomicInteger OBSERVED_SCENARIOS = new AtomicInteger();
    static final AtomicInteger RUN_AROUND_CALLS = new AtomicInteger();
    static final AtomicInteger SCENARIO_AROUND_CALLS = new AtomicInteger();
    static final AtomicInteger STEP_AROUND_CALLS = new AtomicInteger();
    static final AtomicInteger RETRY_ATTEMPTS = new AtomicInteger();

    record Money(BigDecimal amount, String currency) {}

    record LineItem(String item, int qty) {}

    record Payload(String body) {}

    record TagCode(String raw) {}

    private Money balance = new Money(BigDecimal.ZERO, "USD");
    private int count;
    private List<LineItem> lastItems = List.of();
    private Payload lastPayload = new Payload("");
    private String lastKey = "";

    @ParameterType(value = "{money}", regexps = "([0-9]+\\.[0-9]{2}) ([A-Z]{3})", valueGroup = 0, example = "10.00 USD")
    Money parseMoney(String raw) {
        String[] parts = raw.split(" ", 2);
        return new Money(new BigDecimal(parts[0]), parts[1]);
    }

    @DataTableType
    List<LineItem> lineItems(DataTable table) {
        return table.asMaps().stream()
                .map(row -> new LineItem(row.get("item"), Integer.parseInt(row.get("qty"))))
                .toList();
    }

    @DocStringType({"json", "application/json"})
    Payload jsonPayload(String body) {
        return new Payload(body.strip());
    }

    @DefaultConverter
    Object defaultTagCode(Object raw, Type target) {
        if (target == TagCode.class && raw instanceof String text) {
            return new TagCode(text);
        }
        throw new IllegalArgumentException("unsupported target " + target + " for " + raw);
    }

    @Around(scope = "run", order = 1)
    static void aroundRun(Execution execution) throws Throwable {
        RUN_AROUND_CALLS.incrementAndGet();
        execution.proceed();
    }

    @Around(scope = "scenario", order = 1)
    @Where("@java-hooked")
    void aroundScenario(Execution execution) throws Throwable {
        SCENARIO_AROUND_CALLS.incrementAndGet();
        execution.proceed();
    }

    @Around(scope = "feature", order = 1)
    @Where("@java-hooked")
    void aroundFeature(Execution execution) throws Throwable {
        STEP_AROUND_CALLS.incrementAndGet();
        execution.proceed();
    }

    @Observer(order = 1)
    static void observeCompleted(Completed completed) {
        if (completed.node().descriptor().kind().name().equals("SCENARIO")) {
            OBSERVED_SCENARIOS.incrementAndGet();
        }
    }

    @JavaDomainStep("a Java wallet with {money}")
    void wallet(Money money) {
        this.balance = money;
    }

    @When("Java adds {int} items with tax {double} and big {biginteger}")
    void addNumbers(int qty, double tax, BigInteger big) {
        Assertions.assertThat(tax).isGreaterThanOrEqualTo(0.0);
        Assertions.assertThat(big).isPositive();
        this.count += qty;
    }

    @When("Java receives line items:")
    void receiveItems(List<LineItem> items) {
        this.lastItems = items;
    }

    @When("Java receives transposed pairs:")
    void receiveTransposed(@Transpose DataTable table) {
        Map<String, String> map = table.asMaps().get(0);
        this.lastKey = map.get("k");
    }

    @When("Java receives payload:")
    void receivePayload(Payload payload) {
        this.lastPayload = payload;
    }

    @When("Java accepts defaulted code {string}")
    void acceptDefaulted(TagCode code) {
        Assertions.assertThat(code.raw()).isNotBlank();
        this.lastKey = code.raw();
    }

    @Step("Java wildcard step {string}")
    void wildcardStep(String label) {
        this.lastKey = label;
    }

    @When("a flaky Java call succeeds on attempt {int}")
    void flakyJava(int target) {
        if (RETRY_ATTEMPTS.incrementAndGet() < target) {
            throw new AssertionError("Transient Java failure");
        }
    }

    @Then("the Java wallet holds {money} and {int} items")
    void verifyWallet(Money expected, int expectedCount) {
        Assertions.assertThat(balance).isEqualTo(expected);
        Assertions.assertThat(count).isEqualTo(expectedCount);
    }

    @Then("Java recorded {int} line items and payload {string}")
    void verifyItemsAndPayload(int expectedCount, String expectedBody) {
        Assertions.assertThat(lastItems).hasSize(expectedCount);
        Assertions.assertThat(lastPayload.body()).isEqualTo(expectedBody);
    }

    @Then("Java last key is {string}")
    void verifyLastKey(String expected) {
        Assertions.assertThat(lastKey).isEqualTo(expected);
    }

    @Given("Java runs outline value {string} and number {int}")
    void outlineStep(String label, int n) {
        Assertions.assertThat(label).isNotBlank();
        Assertions.assertThat(n).isGreaterThan(0);
    }
}
