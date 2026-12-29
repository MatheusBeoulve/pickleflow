package features.kinds;

import com.acme.shop.support.RunRecorder;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.ParameterType;
import io.github.pickleflow.platform.api.Execution;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A step for each kind of input the generated bridges convert for PickleFlow's own glue, recording what it received
 * as {@code kinds:...}; the converters it declares, instance and static; and arounds of its scenarios and steps.
 */
public class InputKindSteps {

    public record Grade(String letter) {}

    public record Markdown(String text) {}

    public record Book(String title, int pages) {}

    public record Shelf(String name, int rows) {}

    private final RunRecorder recorder;

    public InputKindSteps(RunRecorder recorder) {
        this.recorder = recorder;
    }

    // Built-in parameter types --------------------------------------------------------------------------------------

    @Given("the integers {byte} {short} {int} {long} and {biginteger}")
    public void integers(byte b, short s, int i, long l, BigInteger big) {
        recorder.record("kinds:integers:" + b + "|" + s + "|" + i + "|" + l + "|" + big);
    }

    @Given("the boxed integers {byte} {short} {int} and {long}")
    public void boxedIntegers(Byte b, Short s, Integer i, Long l) {
        recorder.record("kinds:boxed-integers:" + b + "|" + s + "|" + i + "|" + l);
    }

    @Given("the widened integers {byte} {short} and {int}")
    public void widenedIntegers(long fromByte, BigInteger fromShort, Long fromInt) {
        recorder.record("kinds:widened-integers:" + fromByte + "|" + fromShort + "|" + fromInt);
    }

    @Given("the decimals {float} {double} and {bigdecimal}")
    public void decimals(float f, double d, BigDecimal big) {
        recorder.record("kinds:decimals:" + f + "|" + d + "|" + big);
    }

    @Given("the boxed decimals {float} and {double} and the widened {float}")
    public void boxedDecimals(Float f, Double d, BigDecimal fromFloat) {
        recorder.record("kinds:boxed-decimals:" + f + "|" + d + "|" + fromFloat);
    }

    @Given("the flags {} and {}")
    public void flags(boolean primitive, Boolean boxed) {
        recorder.record("kinds:flags:" + primitive + "|" + boxed);
    }

    @Given("the text {string} and {word}")
    public void text(String quoted, String word) {
        recorder.record("kinds:text:" + quoted + "|" + word);
    }

    // Declared and default parameter types --------------------------------------------------------------------------

    @ParameterType(value = "{grade}", regexps = "[A-F][+-]?")
    public Grade grade(String raw) {
        return new Grade(raw);
    }

    @ParameterType(value = "{share}", regexps = "\\d+%")
    public static int share(String raw) {
        return Integer.parseInt(raw.substring(0, raw.length() - 1));
    }

    @Given("the grade {grade} from an instance converter")
    public void grade(Grade grade) {
        recorder.record("kinds:grade:" + grade.letter());
    }

    @Given("the share {share} from a static converter returning a primitive")
    public void share(int share) {
        recorder.record("kinds:share:" + share);
    }

    @Given("the boxed share {share} from the same converter")
    public void boxedShare(Integer share) {
        recorder.record("kinds:boxed-share:" + share);
    }

    @Given("the wait is {word} seconds, by the default converter")
    public void waitFor(Duration wait) {
        recorder.record("kinds:wait:" + wait);
    }

    // Doc strings ---------------------------------------------------------------------------------------------------

    @DocStringType("markdown")
    public static Markdown markdown(String text) {
        return new Markdown(text);
    }

    @Given("the note reads:")
    public void note(DocString note) {
        recorder.record("kinds:note:" + note.contentType() + ":" + note.content().replace('\n', '/'));
    }

    @Given("the markdown reads:")
    public void markdown(Markdown markdown) {
        recorder.record("kinds:markdown:" + markdown.text());
    }

    @Given("the payload reads:")
    public void payload(Map<String, String> byContentType) {
        recorder.record("kinds:payload:" + byContentType);
    }

    // Data tables ---------------------------------------------------------------------------------------------------

    @DataTableType
    public List<Book> books(DataTable table) {
        return table.asMaps().stream()
                .map(row -> new Book(row.get("title"), Integer.parseInt(row.get("pages"))))
                .toList();
    }

    @DataTableType
    public static List<Shelf> shelves(DataTable table) {
        return table.asLists().stream().map(row -> new Shelf(row.get(0), Integer.parseInt(row.get(1)))).toList();
    }

    @Given("the raw table:")
    public void rawTable(DataTable table) {
        recorder.record("kinds:raw-table:" + table.asLists());
    }

    @Given("the books:")
    public void books(List<Book> books) {
        recorder.record("kinds:books:" + books);
    }

    @Given("the shelves:")
    public void shelves(List<Shelf> shelves) {
        recorder.record("kinds:shelves:" + shelves);
    }

    @Given("the settings:")
    public void settings(Map<String, String> settings) {
        recorder.record("kinds:settings:" + new TreeMap<>(settings));
    }

    // Arounds -------------------------------------------------------------------------------------------------------

    @Around(scope = "scenario")
    public void aroundScenario(Execution scenario) throws Throwable {
        recorder.record("kinds:around-scenario:" + scenario.node().descriptor().name());
        scenario.proceed();
    }

    @Around(scope = "step")
    public void aroundStep(Execution step) throws Throwable {
        recorder.record("kinds:around-step");
        step.proceed();
    }
}
