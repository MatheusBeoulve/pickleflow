package io.github.pickleflow.gherkin.tag;

import io.github.pickleflow.gherkin.DefaultGherkin;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTagException;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.github.pickleflow.gherkin.model.tag.MetaTagViolation.Kind;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import io.github.pickleflow.gherkin.model.testing.TagLookup;
import io.github.pickleflow.gherkin.syntax.tag.MetaTagValidator;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.DOUBLE;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.FLOAT;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.INT;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.LONG;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.SHORT;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.STRING;
import static io.github.pickleflow.gherkin.model.testing.TagTypeBuilder.tagType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

class TagTypeTest {

    private static final TagType RETRY = tagType("Retry")
            .targets(MetaTarget.SCENARIO)
            .attribute("maxAttempts", AttributeType.of(INT), 3)
            .build();

    private static final TagType OWNER = tagType("Owner")
            .aliases("Dono", "Propietario")
            .attribute("team", AttributeType.of(STRING))
            .build();

    private static final TagType NUMBERS = tagType("Numbers")
            .attribute("d", AttributeType.of(DOUBLE), 0.0d)
            .attribute("f", AttributeType.of(FLOAT), 0.0f)
            .attribute("i", AttributeType.of(INT), 0)
            .attribute("l", AttributeType.of(LONG), 0L)
            .attribute("s", AttributeType.of(SHORT), (short) 0)
            .build();

    @Test
    void reportsAndRefusesUnknownAttributes() {
        Feature feature = DefaultGherkin.standard().parse("""
                # extended: true
                Feature: Checkout
                  @Retry(maxAtempts = 5)
                  Scenario: Pays
                    Given a cart
                """, null).get(0);

        assertThat(MetaTagValidator.of(List.of(RETRY)).validate(feature)).singleElement()
                .satisfies(violation -> {
                    assertThat(violation.kind()).isEqualTo(Kind.UNKNOWN_ATTRIBUTE);
                    assertThat(violation.message()).isEqualTo("@Retry has no attribute 'maxAtempts'");
                });
        assertThat(TagValues.unknownAttributes(RETRY, TagSyntax.parse("@Retry(maxAtempts = 5)")))
                .containsExactly("maxAtempts");
        assertThat(TagValues.unknownAttributes(OWNER, TagSyntax.parse("@Owner(\"core\")"))).isEmpty();
        assertThatThrownBy(() -> TagValues.values(RETRY, TagSyntax.parse("@Retry(maxAtempts = 5)")))
                .isInstanceOf(MetaTagException.class).hasMessageContaining("no attribute maxAtempts");
    }

    @Test
    void findsTagsByTheirAliasesAndAddedNames() {
        Feature feature = DefaultGherkin.standard().parse("""
                # extended: true
                @Dono(team = "core") @Reintentar(maxAttempts = 2)
                Feature: Checkout
                  Scenario: Pays
                    Given a cart
                """, null).get(0);

        assertThat(OWNER.names()).containsExactly("Owner", "Dono", "Propietario");
        assertThat(TagLookup.nearest(ModelQueryTarget.of(feature), OWNER)).get().extracting(values -> values.get("team"))
                .isEqualTo("core");
        assertThat(MetaTagValidator.of(List.of(OWNER, RETRY))
                .alias("Reintentar", RETRY).strict().validate(feature))
                .extracting(MetaTagViolation::kind, MetaTagViolation::tag)
                .containsExactly(tuple(Kind.NOT_ALLOWED_HERE, "Reintentar"));
        assertThat(MetaTagValidator.of(List.of(OWNER, RETRY)).strict().validate(feature))
                .extracting(MetaTagViolation::kind, MetaTagViolation::tag)
                .containsExactly(tuple(Kind.UNKNOWN, "Reintentar"));
        assertThatThrownBy(() -> MetaTagValidator.of(List.of(OWNER))
                .alias("Reintentar", RETRY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void readsNumbersOnlyWithoutLosingAnything() {
        Map<String, Object> exact = TagValues.values(NUMBERS,
                TagSyntax.parse("@Numbers(i = \"3\", l = 5000000000, s = 2.0, d = 1.5, f = 0.25)"));
        assertThat(exact).containsExactlyInAnyOrderEntriesOf(
                Map.of("i", 3, "l", 5_000_000_000L, "s", (short) 2, "d", 1.5, "f", 0.25f));

        for (String lossy : List.of("@Numbers(i = 9999999999)", "@Numbers(i = 1.5)", "@Numbers(l = 1.9)",
                "@Numbers(s = 40000)", "@Numbers(i = true)", "@Numbers(i = \"x\")", "@Numbers(d = 1e400)",
                "@Numbers(f = 1e40)")) {
            assertThatThrownBy(() -> TagValues.values(NUMBERS, TagSyntax.parse(lossy))).as(lossy)
                    .isInstanceOf(MetaTagException.class);
        }
        Feature feature = DefaultGherkin.standard().parse("# extended: true\n@Numbers(i = 1.5)\nFeature: x\n", null)
                .get(0);
        assertThat(MetaTagValidator.of(List.of(NUMBERS)).validate(feature)).singleElement()
                .satisfies(violation -> {
                    assertThat(violation.kind()).isEqualTo(Kind.INVALID);
                    assertThat(violation.message()).contains("'1.5' is not a whole number in the range of int");
                });
    }
}
