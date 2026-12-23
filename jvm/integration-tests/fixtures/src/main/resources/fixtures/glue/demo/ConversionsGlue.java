package demo;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DefaultConverter;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.Transpose;
import io.github.pickleflow.glue.annotation.api.When;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Type;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class ConversionsGlue {

    public record AccountEntry(String name, String tier) {}

    public record Envelope(String source, String body) {}

    private static final AtomicInteger TRANSIENT_ATTEMPTS = new AtomicInteger();

    private String lastEnvelope = "";
    private Duration lastTimeout = Duration.ZERO;
    private String lastDiscount = "";

    @DataTableType
    public AccountEntry accountEntry(DataTable table) {
        return new AccountEntry(table.cell(1, 0), table.cell(1, 1));
    }

    @DataTableType
    public Envelope tableEnvelope(DataTable table) {
        return new Envelope("table", table.cell(0, 0));
    }

    @DocStringType("xml")
    public Envelope xmlEnvelope(String body) {
        return new Envelope("xml", body);
    }

    @DefaultConverter
    public Object convert(Object from, Type target) {
        if (target == Duration.class) {
            return Duration.ofSeconds(Long.parseLong(from.toString()));
        }
        if (from instanceof DataTable table) {
            return table.asMap();
        }
        if (from instanceof DocString docString) {
            return Map.of(docString.contentType(), docString.content());
        }
        return from.toString();
    }

    @When("an account profile is loaded:")
    public void accountProfile(@Transpose AccountEntry entry) {
        if (entry.name().isBlank() || entry.tier().isBlank()) {
            throw new AssertionError("Invalid account entry");
        }
    }

    @When("the gateway timeout is {} seconds")
    public void timeout(Duration duration) {
        this.lastTimeout = duration;
    }

    @When("dispatch envelope")
    public void dispatchEmpty() {
        this.lastEnvelope = "none";
    }

    @When("dispatch envelope")
    public void dispatchWithPayload(Envelope envelope) {
        this.lastEnvelope = envelope.source() + ":" + envelope.body();
    }

    @When(value = "^apply(?: (\\d+)%)? discount(?: code (\\w+))?$", patternKind = StepType.PatternKind.REGEX)
    public void applyDiscount(@Nullable Integer percent, @Nullable String code) {
        this.lastDiscount = percent + ":" + code;
    }

    @When("a flaky inventory check passes after {int} attempts")
    public void flakyCheck(int expectedAttempts) {
        int attempt = TRANSIENT_ATTEMPTS.incrementAndGet();
        if (attempt < expectedAttempts) {
            throw new AssertionError("Transient inventory glitch #" + attempt);
        }
    }

    @Then("the conversion summary matches {string}")
    public void verifySummary(String expected) {
        String actual = lastTimeout + "|" + lastEnvelope + "|" + lastDiscount;
        if (!actual.contains(expected)) {
            throw new AssertionError("Expected summary containing '" + expected + "', got '" + actual + "'");
        }
    }
}
