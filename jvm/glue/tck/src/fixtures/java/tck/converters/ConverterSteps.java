package tck.converters;

import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.glue.annotation.api.DataTableType;
import io.github.pickleflow.glue.annotation.api.DefaultConverter;
import io.github.pickleflow.glue.annotation.api.DocStringType;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.ParameterType;

import java.lang.reflect.Type;

/** Converters that cannot be: CONVERTER_SIGNATURE_INVALID and CONVERTER_DUPLICATE. */
public class ConverterSteps {

    /** A target type. */
    public record Box(String content) {}

    @ParameterType(value = "{nothing}", regexps = "x")
    public void nothing(String raw) {}

    @ParameterType(value = "{number}", regexps = "\\d+")
    public Integer number(int raw) {
        return raw;
    }

    @ParameterType(value = "{broken}", regexps = "(")
    public String broken(String raw) {
        return raw;
    }

    /** Its example is no {colour}: what is wrong is the example alone, and the type still serves {@link #paint}. */
    @ParameterType(value = "{colour}", regexps = "red|blue", example = "green")
    public String colour(String raw) {
        return raw;
    }

    @Given("the wall is painted {colour}")
    public void paint(String colour) {}

    @DataTableType
    public Box tableFromText(String raw) {
        return new Box(raw);
    }

    @DocStringType("box")
    public Box docFromNumber(int raw) {
        return new Box("");
    }

    @DefaultConverter
    public Object wrongDefault(String from) {
        return from;
    }

    @ParameterType(value = "{token}", regexps = "\\w+")
    public String token(String raw) {
        return raw;
    }

    @ParameterType(value = "{token}", regexps = "[a-z]+")
    public String otherToken(String raw) {
        return raw;
    }

    @DataTableType
    public Box box(DataTable table) {
        return new Box("");
    }

    @DataTableType
    public Box otherBox(DataTable table) {
        return new Box("");
    }

    @DocStringType("xml")
    public Box xml(String body) {
        return new Box(body);
    }

    @DocStringType("XML")
    public Box otherXml(String body) {
        return new Box(body);
    }

    @DefaultConverter
    public Object convert(Object from, Type to) {
        return from;
    }

    @DefaultConverter
    public Object otherConvert(Object from, Type to) {
        return from;
    }
}
