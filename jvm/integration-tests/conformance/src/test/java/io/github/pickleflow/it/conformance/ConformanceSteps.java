package io.github.pickleflow.it.conformance;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.Step;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.PendingException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The conformance kit's glue, in Java: the steps and arounds {@code conformance/README.md} defines. One instance serves
 * a scenario, so the sum, the text and the table start afresh in each; the failures counted by name last the run.
 */
public class ConformanceSteps {

    private static final Map<String, Integer> FAILURES = new ConcurrentHashMap<>();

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

    @Step("the text is {string}")
    public void textIs(String expected) {
        if (!text.equals(expected)) {
            throw new AssertionError("expected the text to be " + expected + " but was " + text);
        }
    }

    @Step("row {int} column {int} of the table is {string}")
    public void cellIs(int row, int column, String expected) {
        String cell = table.get(row - 1).get(column - 1);
        if (!cell.equals(expected)) {
            throw new AssertionError("expected row " + row + " column " + column + " to be " + expected + " but was "
                    + cell);
        }
    }

    @Step("a step that fails the first {int} times for {string}")
    public void failsTheFirst(int times, String name) {
        int run = FAILURES.merge(name, 1, Integer::sum);
        if (run <= times) {
            throw new AssertionError(name + " failed on try " + run);
        }
    }

    @Around(scope = "scenario")
    @Where("@seeded")
    public void seeded(Execution scenario) throws Throwable {
        sum = 10;
        scenario.proceed();
    }

    @Around(scope = "scenario")
    @Where("@around-fails")
    public void aroundFails(Execution scenario) {
        throw new AssertionError("the around failed");
    }

    /** Forgets the failures counted by name, as a new run starts. */
    static void newRun() {
        FAILURES.clear();
    }

    @Step("the table has {int} rows")
    public void tableHas(int expected) {
        if (table.size() != expected) {
            throw new AssertionError("expected " + expected + " rows but the table has " + table.size());
        }
    }
}
