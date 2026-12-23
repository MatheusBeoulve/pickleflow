package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.syntax.Literals.LiteralException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

class LiteralsTest {

    @Test
    void numbersTakeTheSmallestTypeTheirSizeAndSuffixAllow() {
        assertThat(Literals.number("3")).isEqualTo(3);
        assertThat(Literals.number("+3")).isEqualTo(3);
        assertThat(Literals.number("-7")).isEqualTo(-7);
        assertThat(Literals.number("5L")).isEqualTo(5L);
        assertThat(Literals.number("3000000000")).isEqualTo(3_000_000_000L);
        assertThat(Literals.number("99999999999999999999")).isEqualTo(new BigInteger("99999999999999999999"));
        assertThat(Literals.number("2.50")).isEqualTo(new BigDecimal("2.50"));
        assertThat(Literals.number("1e3")).isEqualTo(new BigDecimal("1e3"));
        assertThat(Literals.number("2d")).isEqualTo(new BigDecimal("2"));
        assertThat(Literals.number("1.5f")).isEqualTo(new BigDecimal("1.5"));
    }

    @Test
    void aNonNumberIsRefused() {
        assertThatThrownBy(() -> Literals.number("three")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("three");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "`\"plain\"`             | plain",
        "`'single'`              | single",
        "`\"a\\\"b\"`            | a\"b",
        "`'it\\'s'`              | it's",
        "`\"back\\\\slash\"`     | back\\slash",
        "`\"caf\\u00e9\"`        | café",
    })
    void stringsReadTheirEscapes(String literal, String value) {
        assertThat(Literals.string(literal)).isEqualTo(value);
    }

    @Test
    void controlEscapesBecomeTheirCharacters() {
        assertThat(Literals.string("\"\\n\\t\\r\\b\\f\"")).isEqualTo("\n\t\r\b\f");
        assertThat(Literals.string("\"\"")).isEmpty();
    }

    @Test
    void anUnclosedStringSpansTheWholeLiteral() {
        assertThatThrownBy(() -> Literals.string("\"open")).asInstanceOf(type(LiteralException.class))
                .satisfies(e -> {
                    assertThat(e.problem()).isEqualTo(Problem.STRING_NOT_CLOSED);
                    assertThat(e.offset()).isZero();
                    assertThat(e.length()).isEqualTo(5);
                });
        assertThatThrownBy(() -> Literals.string("\"ends in \\")).asInstanceOf(type(LiteralException.class))
                .extracting(LiteralException::problem).isEqualTo(Problem.STRING_NOT_CLOSED);
    }

    @Test
    void anUnknownEscapeIsReportedWhereItIs() {
        assertThatThrownBy(() -> Literals.string("\"a\\qb\"")).asInstanceOf(type(LiteralException.class))
                .satisfies(e -> {
                    assertThat(e.problem()).isEqualTo(Problem.ESCAPE_INVALID);
                    assertThat(e.offset()).isEqualTo(2);
                    assertThat(e.length()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("\\q");
                });
    }

    @Test
    void aUnicodeEscapeNeedsFourHexDigits() {
        assertThatThrownBy(() -> Literals.string("\"\\uZZZZ\"")).asInstanceOf(type(LiteralException.class))
                .satisfies(e -> {
                    assertThat(e.problem()).isEqualTo(Problem.ESCAPE_INVALID);
                    assertThat(e.offset()).isEqualTo(1);
                    assertThat(e.length()).isEqualTo(6);
                    assertThat(e.getCause()).isInstanceOf(NumberFormatException.class);
                });
        assertThatThrownBy(() -> Literals.string("\"\\u12\"")).asInstanceOf(type(LiteralException.class))
                .satisfies(e -> {
                    assertThat(e.problem()).isEqualTo(Problem.ESCAPE_INVALID);
                    assertThat(e.offset()).isEqualTo(1);
                    assertThat(e.length()).as("the escape up to the closing quote").isEqualTo(4);
                });
        assertThatThrownBy(() -> Literals.string("\"\\u+041\"")).asInstanceOf(type(LiteralException.class))
                .extracting(LiteralException::problem).isEqualTo(Problem.ESCAPE_INVALID);
        assertThatThrownBy(() -> Literals.string("\"\\u-041\"")).asInstanceOf(type(LiteralException.class))
                .extracting(LiteralException::problem).isEqualTo(Problem.ESCAPE_INVALID);
    }

    @Test
    void aLiteralIsOneQuotedString() {
        assertThatThrownBy(() -> Literals.string("plain")).isInstanceOf(IllegalArgumentException.class)
                .isNotInstanceOf(LiteralException.class);
        assertThatThrownBy(() -> Literals.string("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Literals.string("\"a\" \"b\"")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Not one string");
    }
}
