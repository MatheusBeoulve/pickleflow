package io.github.pickleflow.it.conformance;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.glue.annotation.api.Step;
import io.github.pickleflow.platform.api.PendingException;

import java.util.List;

/**
 * The conformance kit's glue, in Java: the steps {@code conformance/README.md} defines. One instance serves a
 * scenario, so the sum, the text and the table start afresh in each.
 */
public class ConformanceSteps {

    private int sum;
    private String text = "";
    private List<List<String>> table = List.of();

    @Step("a step that passes")
    public void passes() {
        // passes
    }

    @Step("a step that fails with {string}")
    public void failsWith(String message) {
        throw new AssertionError(message);
    }

    @Step("a step that is pending")
    public void pending() {
        throw new PendingException("not written yet");
    }

    @Step("{int} is added")
    public void add(int number) {
        sum += number;
    }

    @Step("the sum is {int}")
    public void sumIs(int expected) {
        if (sum != expected) {
            throw new AssertionError("expected the sum to be " + expected + " but was " + sum);
        }
    }

    @Step("the text:")
    public void text(DocString docString) {
        text = docString.content();
    }

    @Step("the text has {int} lines")
    public void textHas(int expected) {
        long lines = text.lines().count();
        if (lines != expected) {
            throw new AssertionError("expected " + expected + " lines but the text has " + lines);
        }
    }

    @Step("the table:")
    public void table(DataTable rows) {
        table = rows.rows();
    }

    @Step("the table has {int} rows")
    public void tableHas(int expected) {
        if (table.size() != expected) {
            throw new AssertionError("expected " + expected + " rows but the table has " + table.size());
        }
    }
}
