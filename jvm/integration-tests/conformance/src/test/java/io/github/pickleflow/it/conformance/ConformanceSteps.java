package io.github.pickleflow.it.conformance;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.ParameterType;
import io.github.pickleflow.glue.annotation.api.Step;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.platform.api.Execution;
import io.github.pickleflow.platform.api.PendingException;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The conformance kit's glue, in Java: the steps and arounds {@code conformance/README.md} defines. One instance serves
 * a scenario, so the sum, the text and the table start afresh in each; the failures counted by name last the run.
 */
public class ConformanceSteps {

    private static final Map<String, Integer> FAILURES = new ConcurrentHashMap<>();

    /** How long scenarios wait for one another at a meeting, in milliseconds. */
    private static final long MEETING_WAIT = 2_000;

    /** How long a scenario uses a thing, in milliseconds. */
    private static final long USE = 200;

    private static final Map<String, Meeting> MEETINGS = new ConcurrentHashMap<>();

    private static final Map<String, AtomicInteger> USERS = new ConcurrentHashMap<>();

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

    @Around(scope = "step")
    @Where("@counted-steps")
    public void countedSteps(Execution step) throws Throwable {
        sum += 1;
        step.proceed();
    }

    @Around(scope = "step")
    @Where("@step-around-fails")
    public void stepAroundFails(Execution step) {
        throw new AssertionError("the step around failed");
    }

    @Step("the word {word} is kept")
    public void keepWord(String word) {
        text = word;
    }

    @Step("the quote {string} is kept")
    public void keepQuote(String quote) {
        text = quote;
    }

    @Step("everything after the colon is kept: {}")
    public void keepRest(String rest) {
        text = rest;
    }

    @Step("{double} is {int} hundredths")
    public void hundredths(double number, int hundredths) {
        long found = Math.round(number * 100);
        if (found != hundredths) {
            throw new AssertionError("expected " + hundredths + " hundredths but was " + found);
        }
    }

    @Step(value = "^the numbers (\\d+) and (\\d+) are added$", patternKind = StepType.PatternKind.REGEX)
    public void addBoth(int first, int second) {
        sum += first + second;
    }

    @Step(value = "^the date ((\\d+)-(\\d+)) is kept$", patternKind = StepType.PatternKind.REGEX)
    public void keepDate(String date) {
        text = date;
    }

    @Step(value = "^I have (\\d+) coin(s)?$", patternKind = StepType.PatternKind.REGEX)
    public void coins(int coins, @Nullable String plural) {
        text = coins + "/" + (plural == null ? "none" : plural);
    }

    @ParameterType(value = "{color}", regexps = "red|green|blue")
    public String color(String color) {
        return color.toUpperCase(Locale.ROOT);
    }

    @ParameterType(value = "{sku}", regexps = "SKU-(\\w+)", valueGroup = 1)
    public String sku(String code) {
        return code;
    }

    @Step("the color {color} is kept")
    public void keepColor(String color) {
        text = color;
    }

    @Step("the product {sku} is kept")
    public void keepProduct(String code) {
        text = code;
    }

    @Step("cucumber(s) are written as is")
    public void literal() {
    }

    @Step("{int} scenarios meet at {string}")
    public void meet(int scenarios, String place) throws InterruptedException {
        MEETINGS.computeIfAbsent(place, name -> new Meeting()).meet(scenarios, place);
    }

    @Step("{string} is used by at most {int} at once")
    public void use(String thing, int most) throws InterruptedException {
        AtomicInteger users = USERS.computeIfAbsent(thing, name -> new AtomicInteger());
        int now = users.incrementAndGet();
        try {
            if (now > most) {
                throw new AssertionError(thing + " was used by " + now + " at once");
            }
            Thread.sleep(USE);
        } finally {
            users.decrementAndGet();
        }
    }

    /** Forgets the failures counted by name, the meetings and the users, as a new run starts. */
    static void newRun() {
        FAILURES.clear();
        MEETINGS.clear();
        USERS.clear();
    }

    /** Where scenarios wait for one another: every {@code scenarios} arriving together make one meeting. */
    private static final class Meeting {

        private int waiting;
        private int held;

        synchronized void meet(int scenarios, String place) throws InterruptedException {
            int meeting = held;
            waiting++;
            if (waiting == scenarios) {
                waiting = 0;
                held++;
                notifyAll();
                return;
            }
            long deadline = System.nanoTime() + MEETING_WAIT * 1_000_000;
            while (held == meeting) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    int met = waiting;
                    waiting--;
                    throw new AssertionError("only " + met + " of " + scenarios + " scenarios met at " + place);
                }
                wait(left / 1_000_000 + 1);
            }
        }
    }

    @Step("the table has {int} rows")
    public void tableHas(int expected) {
        if (table.size() != expected) {
            throw new AssertionError("expected " + expected + " rows but the table has " + table.size());
        }
    }
}
