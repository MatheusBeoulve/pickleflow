package io.github.pickleflow.gherkin.tag;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.Word;
import org.junit.jupiter.api.Test;

import java.lang.annotation.RetentionPolicy;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

class TagSyntaxTest {

    @Test
    void printsWhatItReads() {
        for (String text : List.of("@Smoke", "@Retry(3)", "@Epic(\"Payments\")",
                "@Retry(maxAttempts = 3, delayMs = 250, reason = \"flaky \\\"external\\\" service\")",
                "@Environments([\"staging\", \"prod\"])", "@Issues([{ \"1\" }, { \"2\" }])",
                "@Owners([{ name = \"Roberto da Silva\", access = FULL }, { name = Julia, access = \"LIMITED\" }])",
                "@Empty({})", "@Single({ \"v\" })",
                "@Audit(by = { id = \"U100\", role = \"admin\" })", "@Flags(on = true, off = false)", "@Empty([])")) {
            Tag tag = TagSyntax.read(text).tags().get(0);
            assertThat(TagSyntax.print(tag)).as(text).isEqualTo(text);
        }

        Tag owners = TagSyntax.parse(
                "@Owners([{ name = 'Roberto da Silva', access = FULL }, { name = Julia, access = \"LIMITED\" }])");
        assertThat(owners.value()).contains(List.of(
                Map.of("name", "Roberto da Silva", "access", new Word("FULL")),
                Map.of("name", new Word("Julia"), "access", "LIMITED")));
    }

    @Test
    void readsEveryKindOfValue() {
        Tag tag = TagSyntax.read("@T(i = -3, l = 5L, big = 99999999999, huge = 123456789012345678901234567890,"
                + " d = 2.50, s = 'single', unit = TimeUnit.SECONDS, word = 250ms, trailing = 1,)").tags().get(0);
        assertThat(tag.attributes()).containsEntry("i", -3).containsEntry("l", 5L).containsEntry("big", 99999999999L)
                .containsEntry("huge", new BigInteger("123456789012345678901234567890"))
                .containsEntry("d", new BigDecimal("2.50")).containsEntry("s", "single")
                .containsEntry("unit", new Word("TimeUnit.SECONDS")).containsEntry("word", new Word("250ms"));
    }

    @Test
    void keepsComments() {
        TagSyntax.Reading reading = TagSyntax.read("@A @B(1) # flaky (sometimes");
        assertThat(reading.tags()).containsExactly(Tag.of("A"), Tag.of("B", 1));
        assertThat(reading.comments()).containsExactly(Map.entry(9, " flaky (sometimes"));
    }

    @Test
    void rejectsMalformedTags() {
        for (String text : List.of("Smoke", "@", "@A(", "@A(x = )", "@A(x = 1 y = 2)", "@A(x = 1, x = 2)",
                "@A(\"open)", "@A(\"\\q\")", "@A(null)", "@A({ x = null })", "@A(1, b = 2)", "@A(1)@B",
                "@Issues({ \"1\", \"2\" })", "@Issues([@Issue(\"1\")])", "@Audit(by = @User(id = \"U1\"))")) {
            assertThatThrownBy(() -> TagSyntax.read(text)).as(text)
                    .isInstanceOf(TagSyntax.Malformed.class);
        }
    }

    @Test
    void refusesTagNamesWithWhitespace() {
        assertThatThrownBy(() -> Tag.of("bad name")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("whitespace");
        assertThatThrownBy(() -> Tag.of("tab\tname", 1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(Tag.of("  @trimmed  ").name()).isEqualTo("@trimmed");
    }

    @Test
    void keepsLongValuesLong() {
        Tag tag = Tag.of("V", Map.of("small", 5L, "large", 5_000_000_000L, "int", 5));
        Tag back = TagSyntax.parse(TagSyntax.print(tag));

        assertThat(TagSyntax.print(tag)).contains("small = 5L", "int = 5", "large = 5000000000L").doesNotContain("int = 5L");
        assertThat(back).isEqualTo(tag);
        assertThat(back.attributes().get("small")).isInstanceOf(Long.class);
        assertThat(back.attributes().get("int")).isInstanceOf(Integer.class);
    }

    @Test
    void readsTagsWithCommentsBetweenTheirAttributes() {
        Tag tag = DefaultGherkin.standard().parse("""
                # extended: true
                @Owner( # who owns it
                  team = "checkout", # the team
                  members = [
                    "ana", # lead
                    "bo"
                  ],
                  on = { slack = "#payments" } # a hash inside text stays text
                )
                Feature: F
                """, null).get(0).tags().get(0);

        assertThat(tag.attributes()).containsEntry("team", "checkout")
                .containsEntry("members", List.of("ana", "bo"))
                .containsEntry("on", Map.of("slack", "#payments"));
    }

    @Test
    void printsEveryKindOfValueSoThatItReadsBack() {
        String awkward = "say \"hi\" \\ then\nnext\r\tend";
        String printed = TagSyntax.printValue(awkward);

        assertThat(printed).isEqualTo("\"say \\\"hi\\\" \\\\ then\\nnext\\r\\tend\"");
        assertThat(TagSyntax.parse("@T(" + printed + ")").attributes()).containsEntry("value", awkward);
        assertThat(TagSyntax.printValue(new BigDecimal("1E+3"))).isEqualTo("1000");
        assertThat(TagSyntax.printValue(5L)).isEqualTo("5L");
        assertThat(TagSyntax.printValue(RetentionPolicy.RUNTIME)).isEqualTo("RUNTIME");
        assertThat(TagSyntax.printValue('x')).isEqualTo("\"x\"");
        assertThat(TagSyntax.printValue(URI.create("file:/a"))).as("anything else, as text").isEqualTo("\"file:/a\"");
        assertThat(TagSyntax.printValue(Map.of())).isEqualTo("{}");
        assertThatThrownBy(() -> TagSyntax.printValue(null)).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("A tag attribute cannot be null");
    }

    @Test
    void printsADecimalPastALineOfDigitsWithAnExponentThatReadsBack() {
        Tag huge = TagSyntax.parse("@Limits(high = 1e999999999, low = -2.5e-999999999)");

        String printed = TagSyntax.print(huge);

        assertThat(printed).isEqualTo("@Limits(high = 1E+999999999, low = -2.5E-999999999)");
        assertThat(TagSyntax.parse(printed).attributes()).isEqualTo(huge.attributes());
        assertThat(TagSyntax.printValue(new BigDecimal("1E+99"))).isEqualTo("1" + "0".repeat(99));
        assertThat(TagSyntax.printValue(new BigDecimal("1E+100"))).isEqualTo("1E+100");
        assertThat(TagSyntax.printValue(new BigDecimal("1E-98"))).isEqualTo("0." + "0".repeat(97) + "1");
        assertThat(TagSyntax.printValue(new BigDecimal("1E-99"))).isEqualTo("1E-99");
        assertThat(TagSyntax.printValue(new BigDecimal("2.50"))).isEqualTo("2.50");
    }

    @Test
    void wrapsATagTooLongForItsLineOneAttributePerLine() {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("team", "checkout-core-payments-and-refunds");
        attributes.put("slack", "#checkout-core-payments-and-refunds-alerts");
        Tag owner = Tag.of("Owner", attributes);

        String wrapped = TagSyntax.printWrapped(owner, "  ");

        assertThat(wrapped).isEqualTo("""
                @Owner(
                    team = "checkout-core-payments-and-refunds",
                    slack = "#checkout-core-payments-and-refunds-alerts"
                  )""");
        assertThat(TagSyntax.parse(wrapped).attributes()).isEqualTo(attributes);
        assertThat(TagSyntax.printWrapped(Tag.of("Owner", Map.of("team", "core")), "  ")).as("short")
                .isEqualTo("@Owner(team = \"core\")");
        String longValue = "x".repeat(120);
        assertThat(TagSyntax.printWrapped(Tag.of("Note", longValue), "  ")).as("one attribute does not wrap")
                .isEqualTo("@Note(\"" + longValue + "\")");
    }

    @Test
    void placesTagsOnLaterLinesAtTheirOwnColumn() {
        TagSyntax.Reading reading = TagSyntax.read("@A\n  @B(x = 1)", 10, 5);

        assertThat(reading.tags()).extracting(Tag::line, Tag::column).containsExactly(tuple(10, 5), tuple(11, 3));
    }

    @Test
    void aValueThatIsNoLiteralIsMalformedAtItsOffset() {
        assertThatThrownBy(() -> TagSyntax.read("@A('\\u12')")).isInstanceOf(TagSyntax.Malformed.class)
                .hasMessageContaining("Invalid \\u escape")
                .satisfies(e -> assertThat(((TagSyntax.Malformed) e).offset()).isEqualTo(4));
    }
}
