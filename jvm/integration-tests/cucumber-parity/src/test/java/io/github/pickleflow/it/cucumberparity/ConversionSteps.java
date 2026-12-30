package io.github.pickleflow.it.cucumberparity;

import io.cucumber.datatable.DataTable;
import io.cucumber.docstring.DocString;
import io.cucumber.java.DataTableType;
import io.cucumber.java.DefaultParameterTransformer;
import io.cucumber.java.DocStringType;
import io.cucumber.java.ParameterType;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Steps receiving each kind of argument Cucumber converts, and the transformers they declare: the last step of a
 * scenario checks what they received, so Cucumber and PickleFlow pass it only by converting alike.
 */
public class ConversionSteps {

    public record Grade(String letter) {}

    public record Markdown(String text) {}

    public record Book(String title, int pages) {}

    public record Shelf(String name, int rows) {}

    public record Count(int value) {}

    private final List<String> received = new ArrayList<>();

    @ParameterType("[A-F][+-]?")
    public Grade grade(String letter) {
        return new Grade(letter);
    }

    @ParameterType("\\d+%")
    public static Integer share(String share) {
        return Integer.valueOf(share.substring(0, share.length() - 1));
    }

    @DefaultParameterTransformer
    public Object transform(String value, Type to) {
        // Cucumber gives it a String regex group too: as tzatziki's, it returns the text
        if (to == String.class) {
            return value == null ? "called-with-null" : value;
        }
        if (to == Duration.class) {
            return Duration.ofSeconds(Long.parseLong(value));
        }
        if (to == int.class || to == Integer.class) {
            return Integer.parseInt(value) + 1000;
        }
        throw new IllegalArgumentException("no transformer to " + to);
    }

    @DocStringType(contentType = "markdown")
    public Markdown markdown(String text) {
        return new Markdown(text);
    }

    @DataTableType
    public Book book(Map<String, String> entry) {
        return new Book(entry.get("title"), Integer.parseInt(entry.get("pages")));
    }

    @DataTableType
    public static Shelf shelf(List<String> row) {
        return new Shelf(row.get(0), Integer.parseInt(row.get(1)));
    }

    @DataTableType
    public Count count(String cell) {
        return new Count(Integer.parseInt(cell));
    }

    @Given("the integers {byte} {short} {int} {long} and {biginteger}")
    public void integers(byte b, short s, int i, long l, BigInteger big) {
        received.add(b + "|" + s + "|" + i + "|" + l + "|" + big);
    }

    @Given("the boxed integers {byte} {short} {int} and {long}")
    public void boxedIntegers(Byte b, Short s, Integer i, Long l) {
        received.add(b + "|" + s + "|" + i + "|" + l);
    }

    @Given("the decimals {float} {double} and {bigdecimal}")
    public void decimals(float f, double d, BigDecimal big) {
        received.add(f + "|" + d + "|" + big);
    }

    @Given("the boxed decimals {float} and {double}")
    public void boxedDecimals(Float f, Double d) {
        received.add(f + "|" + d);
    }

    @Given("the text {string} and {word}")
    public void text(String quoted, String word) {
        received.add(quoted + "|" + word);
    }

    @Given("the grade {grade}")
    public void grade(Grade grade) {
        received.add(grade.letter());
    }

    @Given("the share {share}")
    public void share(Integer share) {
        received.add(String.valueOf(share));
    }

    @Given("a wait of {} seconds")
    public void waitFor(Duration wait) {
        received.add(wait.toString());
    }

    // as Cucumber's upstream calculator example takes {int} as a double: reflection widens the Integer it passes
    @Given("the widened numbers {short} {int} {long} and {float}")
    public void widenedNumbers(float fromShort, double fromInt, float fromLong, double fromFloat) {
        received.add(fromShort + "|" + fromInt + "|" + fromLong + "|" + fromFloat);
    }

    // an optional group holding a group of its own: Cucumber passes the inner group, or, when it is absent, what
    // the default transformer makes of null
    @Given("^a message( with key (\\w+))? is sent$")
    public void message(String key) {
        received.add("key=" + key);
    }

    @Given("a block of anything:")
    public void anything(Object block) {
        String content = block instanceof DataTable table ? table.cells().toString()
                : block instanceof DocString docString ? docString.getContent() : "?";
        received.add(block.getClass().getSimpleName() + ":" + content);
    }

    // a group of int's own pattern too: Cucumber takes no regex group as a built-in type
    @Given("^a tally of (\\d+)$")
    public void tally(int count) {
        received.add("tally " + count);
    }

    @Given("^a total of ([\\d]+)$")
    public void total(int count) {
        received.add("total " + count);
    }

    @Given("an anonymous count of {}")
    public void anonymousCount(int count) {
        received.add("anonymous " + count);
    }

    @Given("^a regex wait of (\\d+) seconds$")
    public void regexWait(Duration wait) {
        received.add(wait.toString());
    }

    @Given("the plain text:")
    public void plainText(String text) {
        received.add(text.replace('\n', '/'));
    }

    @Given("the markdown:")
    public void markdown(Markdown markdown) {
        received.add(markdown.toString());
    }

    @Given("the books:")
    public void books(List<Book> books) {
        received.add(books.toString());
    }

    @Given("the shelves:")
    public void shelves(List<Shelf> shelves) {
        received.add(shelves.toString());
    }

    @Given("the counts:")
    public void counts(List<Count> counts) {
        received.add(counts.toString());
    }

    @Given("the rows:")
    public void rows(List<List<String>> rows) {
        received.add(rows.toString());
    }

    @Given("the records:")
    public void records(List<Map<String, String>> records) {
        received.add(records.toString());
    }

    @Given("the cells:")
    public void cells(List<String> cells) {
        received.add(cells.toString());
    }

    @Given("the settings:")
    public void settings(Map<String, String> settings) {
        received.add(new TreeMap<>(settings).toString());
    }

    @Then("the steps received {string}")
    public void stepsReceived(String expected) {
        assertEquals(expected, String.join(" ", received));
    }
}
